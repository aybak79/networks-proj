import { useCallback, useEffect, useRef, useState } from 'react'
import { fetchConversations, fetchHistory, fetchPresence, fetchSync, markConversationRead } from '../services/chatApi'
import { createChatClient } from '../services/realtime/chatClient'
import { getLastTimestamp, getStoredProtocol, setLastTimestamp, storeProtocol } from '../services/session'
import { newId } from '../utils/id'
import { formatClock } from '../utils/time'
import { decryptText, encryptText, isEncryptedBody } from '../utils/e2eCrypto'
import { useAuth } from './authContext'
import { STATUS_RANK, mergeMessages, toUiConversation, toUiMessage, upsertConversation } from './chatHelpers'
import { ChatContext } from './chatContext'

const ACK_TIMEOUT_MS = 8000 // no ACK from the server after this long = "failed"

// ---------- the provider ----------

// Remounts the session whenever a different user logs in, so nobody sees someone else's chats.
export default function ChatProvider({ children }) {
  const { username } = useAuth()
  return <ChatSession key={username ?? 'anonymous'}>{children}</ChatSession>
}

function ChatSession({ children }) {
  const { token, username } = useAuth()
  const [connection, setConnection] = useState('connecting')
  const [protocol, setProtocolState] = useState(getStoredProtocol)
  const [conversations, setConversations] = useState([])
  const [conversationsStatus, setConversationsStatus] = useState('loading') // loading | ready | error
  const [messagesByPeer, setMessagesByPeer] = useState({}) // { friend: [message, ...] }
  const messagesByPeerRef = useRef(messagesByPeer)
  const [historyStatus, setHistoryStatus] = useState({}) // { friend: 'loading' | 'ready' | 'error' }
  // Where the "N unread messages" divider goes in an open chat: { friend: { messageId, count } }.
  // null = checked, nothing was unread. Missing = not checked yet. Removed when you leave the chat.
  const [unreadMarkers, setUnreadMarkers] = useState({})
  // Usernames connected right now (a Set), or null while we cannot know (offline / still loading)
  const [online, setOnline] = useState(null)
  const [chatSecrets, setChatSecrets] = useState(() => {
    try { return JSON.parse(localStorage.getItem(`chat-secrets:${username}`) ?? '{}') } catch { return {} }
  })
  const chatSecretsRef = useRef(chatSecrets)
  useEffect(() => { chatSecretsRef.current = chatSecrets }, [chatSecrets])
  useEffect(() => { messagesByPeerRef.current = messagesByPeer }, [messagesByPeer])

  const clientRef = useRef(null)
  const activePeerRef = useRef(null) // the chat that is open right now
  const pendingRef = useRef(new Map()) // sent but not yet acknowledged: id -> { peer, text }
  const ackTimersRef = useRef(new Map())
  const seenIdsRef = useRef(new Set()) // ids of messages received live (to ignore repeats)
  const reloadTimerRef = useRef(null)

  const setChatSecret = useCallback((peer, secret) => {
    setChatSecrets((prev) => {
      const next = { ...prev }
      if (secret) next[peer] = secret
      else delete next[peer]
      chatSecretsRef.current = next
      localStorage.setItem(`chat-secrets:${username}`, JSON.stringify(next))
      return next
    })
  }, [username])

  const decodeBody = useCallback(async (body, peer) => {
    if (!isEncryptedBody(body)) return body
    return await decryptText(body, chatSecretsRef.current[peer], username, peer) ?? '🔒 Encrypted message'
  }, [username])

  // ----- conversations list -----

  const loadConversations = useCallback(async () => {
    try {
      const list = await fetchConversations()
      const decoded = await Promise.all(list.map(async (c) => ({ ...c, lastMessage: await decodeBody(c.lastMessage, c.friend) })))
      setConversations(decoded.map(toUiConversation))
      setConversationsStatus('ready')
    } catch {
      // keep showing the list we already have if a background refresh fails
      setConversationsStatus((s) => (s === 'ready' ? s : 'error'))
    }
  }, [decodeBody])

  const reloadConversations = useCallback(() => {
    setConversationsStatus('loading')
    loadConversations()
  }, [loadConversations])

  const scheduleConversationsReload = useCallback(() => {
    clearTimeout(reloadTimerRef.current)
    reloadTimerRef.current = setTimeout(loadConversations, 300)
  }, [loadConversations])

  // ----- message helpers -----

  const patchMessage = useCallback((peer, id, patch) => {
    setMessagesByPeer((prev) => {
      const list = prev[peer]
      if (!list) return prev
      return { ...prev, [peer]: list.map((m) => (m.id === id ? { ...m, ...patch(m) } : m)) }
    })
  }, [])

  // Moves a message forward (sending -> sent -> delivered), never backwards.
  const advance = useCallback((peer, id, status, timestamp) => {
    patchMessage(peer, id, (m) =>
        STATUS_RANK[status] > (STATUS_RANK[m.status] ?? -1)
            ? { status, ...(timestamp && m.timestamp == null ? { timestamp } : {}) }
            : {}
    )
  }, [patchMessage])

  // The friend opened the chat: everything we sent them that arrived is now seen
  const markAllSeen = useCallback((peer) => {
    setMessagesByPeer((prev) => {
      const list = prev[peer]
      if (!list) return prev
      return {
        ...prev,
        [peer]: list.map((m) =>
            m.from === 'me' && (m.status === 'sent' || m.status === 'delivered') ? { ...m, status: 'seen' } : m
        ),
      }
    })
  }, [])

  const markRead = useCallback((peer) => {
    setConversations((prev) => prev.map((c) => (c.id === peer ? { ...c, unread: 0 } : c)))
    // best effort: the server then tells the friend that we read their messages
    markConversationRead(peer).catch(() => {})
  }, [])

  // ----- history of one chat -----

  const loadHistory = useCallback(async (peer) => {
    try {
      const list = await fetchHistory(peer, 0)
      const ui = await Promise.all(list.map(async (m) => ({
        ...toUiMessage(m, username), text: await decodeBody(m.body, peer),
        ...(isEncryptedBody(m.body) ? { cipherBody: m.body, encrypted: true } : {}),
      })))
      const newest = Math.max(0, ...ui.filter((m) => m.from === 'them').map((m) => m.timestamp))
      if (newest > getLastTimestamp(username)) setLastTimestamp(username, newest)
      setMessagesByPeer((prev) => ({ ...prev, [peer]: mergeMessages(prev[peer] ?? [], ui) }))
      setHistoryStatus((prev) => ({ ...prev, [peer]: 'ready' }))
      return ui
    } catch {
      setHistoryStatus((prev) => ({ ...prev, [peer]: prev[peer] === 'ready' ? 'ready' : 'error' }))
      return null
    }
  }, [username, decodeBody])

  // Loads the chat, remembers which messages were unread (for the divider), THEN marks it read.
  // The order matters: once the server has marked them read, they no longer look unread.
  const openHistory = useCallback((peer) => {
    loadHistory(peer).then((list) => {
      if (!list || activePeerRef.current !== peer) return
      const unread = list.filter((m) => m.from === 'them' && m.unread)
      setUnreadMarkers((prev) =>
        peer in prev ? prev : { ...prev, [peer]: unread.length ? { messageId: unread[0].id, count: unread.length } : null }
      )
      markRead(peer)
    })
  }, [loadHistory, markRead])

  const openChat = useCallback((peer) => {
    activePeerRef.current = peer
    setHistoryStatus((prev) => ({ ...prev, [peer]: prev[peer] ?? 'loading' }))
    openHistory(peer)
  }, [openHistory])

  const closeChat = useCallback((peer) => {
    if (activePeerRef.current !== peer) return
    activePeerRef.current = null
    setUnreadMarkers((prev) => {
      if (!(peer in prev)) return prev
      const { [peer]: removed, ...rest } = prev // eslint-disable-line no-unused-vars
      return rest
    })
  }, [])

  const reloadHistory = useCallback((peer) => {
    setHistoryStatus((prev) => ({ ...prev, [peer]: 'loading' }))
    openHistory(peer)
  }, [openHistory])

  // ----- sending -----

  // Sends a message over the live connection. If we are offline this does nothing and
  // the message stays "sending" until handleOnline() sends it again.
  const transmit = useCallback((id, peer, body) => {
    if (!clientRef.current?.sendChat(id, peer, body)) return
    clearTimeout(ackTimersRef.current.get(id))
    ackTimersRef.current.set(id, setTimeout(() => {
      patchMessage(peer, id, (m) => (m.status === 'sending' ? { status: 'failed' } : {}))
    }, ACK_TIMEOUT_MS))
  }, [patchMessage])

  const sendMessage = useCallback(async (peer, text) => {
    const id = newId() // the server uses this id to ignore duplicates if we ever send it twice
    const secret = chatSecretsRef.current[peer]
    if (!secret) return false
    const body = await encryptText(text, secret, username, peer)
    if (body.length > 2000) {
      window.alert('This message is too long after encryption. Please shorten it.')
      return false
    }
    pendingRef.current.set(id, { peer, body })
    // Insert optimistically only after encryption and size validation.
    const message = { id, from: 'me', text, timestamp: null, time: formatClock(Date.now()), status: 'sending', ...(secret ? { encrypted: true, cipherBody: body } : {}) }
    setMessagesByPeer((prev) => ({ ...prev, [peer]: [...(prev[peer] ?? []), message] }))
    setConversations((prev) => upsertConversation(prev, { friend: peer, lastMessage: text, timestamp: Date.now(), resetUnread: true }))
    transmit(id, peer, body)
    return true
  }, [transmit, username])

  // ----- incoming -----

  const receiveMessage = useCallback(async (msg) => {
    if (seenIdsRef.current.has(msg.id)) return // already handled (e.g. sent again as SYNC)
    seenIdsRef.current.add(msg.id)

    const peer = msg.from
    if (msg.timestamp > getLastTimestamp(username)) setLastTimestamp(username, msg.timestamp)
    const text = await decodeBody(msg.body, peer)
    setMessagesByPeer((prev) => ({ ...prev, [peer]: mergeMessages(prev[peer] ?? [], [{
      ...toUiMessage(msg, username), text,
      ...(isEncryptedBody(msg.body) ? { encrypted: true, cipherBody: msg.body } : {}),
    }]) }))
    clientRef.current?.sendDelivered(msg.id) // lets the sender see the green check

    // a message for the chat that is open right now is seen immediately, so mark it read (CHAT or SYNC)
    const isOpen = activePeerRef.current === peer
    if (msg.type === 'CHAT') {
      setConversations((prev) =>
          upsertConversation(prev, {
            friend: peer, lastMessage: text, timestamp: msg.timestamp, unreadDelta: isOpen ? 0 : 1,
          })
      )
    } else {
      // SYNC: let the server's numbers (last message, unread) replace our local guess
      scheduleConversationsReload()
    }
    if (isOpen) markRead(peer)
  }, [username, markRead, scheduleConversationsReload, decodeBody])

  const handleMessage = useCallback((msg) => {
    switch (msg.type) {
      case 'CHAT':
      case 'SYNC':
        receiveMessage(msg)
        break
      case 'ACK': {
        // body = id of the message the server accepted
        const pending = pendingRef.current.get(msg.body)
        if (!pending) break
        pendingRef.current.delete(msg.body)
        clearTimeout(ackTimersRef.current.get(msg.body))
        ackTimersRef.current.delete(msg.body)
        advance(pending.peer, msg.body, 'sent', msg.timestamp)
        break
      }
      case 'DELIVERED':
        // body = id of our message that the friend received
        advance(msg.from, msg.body, 'delivered')
        break
      case 'READ':
        // the friend opened the chat (msg.from = the friend)
        markAllSeen(msg.from)
        break
      case 'PRESENCE':
        // msg.from went online or offline. Ignored while we do not know the full list yet.
        setOnline((prev) => {
          if (prev === null) return prev
          const next = new Set(prev)
          if (msg.body === 'ONLINE') next.add(msg.from)
          else next.delete(msg.from)
          return next
        })
        break
      case 'ERROR': {
        console.warn('Server error:', msg.body)
        // msg.ref = id of the message the server rejected (null for errors about no message).
        // Mark that message failed right away and stop re-sending it on reconnect.
        const rejected = msg.ref ? pendingRef.current.get(msg.ref) : null
        if (rejected) {
          pendingRef.current.delete(msg.ref)
          clearTimeout(ackTimersRef.current.get(msg.ref))
          ackTimersRef.current.delete(msg.ref)
          patchMessage(rejected.peer, msg.ref, () => ({ status: 'failed' }))
        }
        break
      }
    }
  }, [receiveMessage, advance, markAllSeen, patchMessage])

  // Runs every time the connection becomes ready (first time and after each reconnect).
   const handleOnline = useCallback(() => {
    // STOMP has no JOIN/SYNC, so it catches up over REST (RAW already does it in its JOIN).
    // The server times this for the metrics page.
    if (protocol === 'stomp') {
      const since = Math.max(0, getLastTimestamp(username) - 1)
      fetchSync(since)
        .then((missed) => missed.forEach((m) => receiveMessage({ ...m, type: 'SYNC' })))
        .catch(() => {})
    }
    loadConversations()
    // who is online right now (the server only pushes changes after this)
    fetchPresence().then((list) => setOnline(new Set(list))).catch(() => {})
    // the open chat may have missed messages while we were away: reload it and mark what we now see as read
    const open = activePeerRef.current
    if (open) loadHistory(open).then((list) => list && activePeerRef.current === open && markRead(open))
    // send again anything the server never acknowledged (duplicates are ignored by id)
    for (const [id, { peer, body }] of pendingRef.current) {
      patchMessage(peer, id, (m) => (m.status === 'failed' ? { status: 'sending' } : {}))
      transmit(id, peer, body)
    }
  }, [protocol, username, receiveMessage, loadConversations, loadHistory, markRead, patchMessage, transmit])

  // ----- lifecycle -----

  // First load of the chats list (also works when the realtime connection cannot be opened)
  useEffect(() => {
    if (!token) return
    let cancelled = false
    fetchConversations()
        .then(async (list) => {
          if (cancelled) return
          const decoded = await Promise.all(list.map(async (c) => ({ ...c, lastMessage: await decodeBody(c.lastMessage, c.friend) })))
          if (cancelled) return
          setConversations(decoded.map(toUiConversation))
          setConversationsStatus('ready')
        })
        .catch(() => {
          if (!cancelled) setConversationsStatus((s) => (s === 'ready' ? s : 'error'))
        })
    return () => {
      cancelled = true
    }
  }, [token, decodeBody])

  // Re-decode current rows when the locally stored secret changes (including wrong secret).
  useEffect(() => {
    for (const peer of Object.keys(messagesByPeerRef.current)) {
      Promise.all((messagesByPeerRef.current[peer] ?? []).map(async (m) => m.cipherBody ? [m.id, await decodeBody(m.cipherBody, peer)] : null))
        .then((items) => setMessagesByPeer((prev) => ({ ...prev, [peer]: (prev[peer] ?? []).map((m) => {
          const item = items.find((entry) => entry?.[0] === m.id)
          return item ? { ...m, text: item[1] } : m
        }) })))
    }
    fetchConversations().then(async (list) => {
      const decoded = await Promise.all(list.map(async (c) => ({ ...c, lastMessage: await decodeBody(c.lastMessage, c.friend) })))
      setConversations(decoded.map(toUiConversation))
    }).catch(() => {})
  }, [chatSecrets, decodeBody])

  // Connection state for the banner. Without a connection we cannot know who is online.
  const handleState = useCallback((state) => {
    setConnection(state)
    if (state !== 'online') setOnline(null)
  }, [])

  // 'online', 'offline', or null when unknown
  const presenceOf = useCallback(
    (name) => (online === null ? null : online.has(name) ? 'online' : 'offline'),
    [online]
  )

  // (Re)creates the connection when the user or the protocol changes
  useEffect(() => {
    if (!token) return
    const client = createChatClient({
      username,
      token,
      protocol,
      getSince: () => Math.max(0, getLastTimestamp(username) - 1),
      onState: handleState,
      onOnline: handleOnline,
      onMessage: handleMessage,
    })
    clientRef.current = client
    client.start()
    return () => {
      client.stop()
      clientRef.current = null
    }
  }, [token, username, protocol, handleOnline, handleMessage, handleState])

  useEffect(() => {
    const ackTimers = ackTimersRef.current
    return () => {
      ackTimers.forEach(clearTimeout)
      clearTimeout(reloadTimerRef.current)
    }
  }, [])

  const retry = useCallback(() => clientRef.current?.retry(), [])

  const setProtocol = useCallback((next) => {
    storeProtocol(next)
    setProtocolState(next)
  }, [])

  const value = {
    connection, retry, protocol, setProtocol,
    conversations, conversationsStatus, reloadConversations,
    messagesByPeer, historyStatus, openChat, closeChat, reloadHistory, sendMessage,
    unreadMarkers, presenceOf,
    chatSecrets, setChatSecret,
  }
  return <ChatContext.Provider value={value}>{children}</ChatContext.Provider>
}
