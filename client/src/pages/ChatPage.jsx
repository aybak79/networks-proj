import { Fragment, useEffect, useRef, useState } from 'react'
import { Link, useParams } from 'react-router-dom'
import { ArrowLeft, EllipsisVertical, Phone, Video } from 'lucide-react'
import Avatar from '../components/Avatar'
import ConnectionBanner from '../components/ConnectionBanner'
import InputBar from '../components/InputBar'
import MessageBubble from '../components/MessageBubble'
import StateView from '../components/StateView'
import UnreadDivider from '../components/UnreadDivider'
import { useChat } from '../context/chatContext'
import './ChatPage.css'

const NO_MESSAGES = []

export default function ChatPage() {
  const { id: peer } = useParams() // the friend's username
  const {
    connection, retry, messagesByPeer, historyStatus,
    openChat, closeChat, reloadHistory, sendMessage, unreadMarkers, presenceOf,
    chatSecrets, setChatSecret,
  } = useChat()
  const bottomRef = useRef(null)
  const dividerRef = useRef(null)
  const firstScrollDone = useRef(false)

  const messages = messagesByPeer[peer] ?? NO_MESSAGES
  const status = historyStatus[peer] ?? 'loading'
  const marker = unreadMarkers[peer] // { messageId, count } | null (nothing unread) | undefined (not checked yet)
  const presence = presenceOf(peer) // 'online' | 'offline' | null (unknown)
  const [secretDrafts, setSecretDrafts] = useState({})
  const secretDraft = secretDrafts[peer] ?? chatSecrets[peer] ?? ''

  // Opening the chat loads its history and marks it as read; leaving it stops that
  useEffect(() => {
    openChat(peer)
    return () => closeChat(peer)
  }, [peer, openChat, closeChat])

  // First time the messages are shown: jump to the unread divider if there is one, otherwise to the newest message.
  // After that, scroll to the newest message whenever the list changes.
  useEffect(() => {
    if (messages.length === 0) return
    if (!firstScrollDone.current) {
      if (status !== 'ready' || marker === undefined) return // wait until we know where the divider goes
      firstScrollDone.current = true
      const target = marker ? dividerRef.current : bottomRef.current
      target?.scrollIntoView({ block: marker ? 'start' : 'end' })
      return
    }
    bottomRef.current?.scrollIntoView({ behavior: 'smooth' })
  }, [messages, status, marker])

  return (
    <div className="chat">
      <header className="chat__header">
        <Link to="/chats" className="icon-btn" aria-label="Back"><ArrowLeft size={24} /></Link>
        <Avatar size={20} />
        <div className="chat__who">
          <div className={`chat__name-wrap ${presence ? 'chat__name-wrap--with-status' : ''}`}>
            <span className="chat__name">{peer}</span>
          </div>
          {presence && (
            <div className="chat__status">
              <span className={`chat__dot chat__dot--${presence}`} />
              <span>{presence === 'online' ? 'Online' : 'Offline'}</span>
            </div>
          )}
        </div>
        <button type="button" className="icon-btn" aria-label="Video call"><Video size={22} /></button>
        <button type="button" className="icon-btn" aria-label="Voice call"><Phone size={19} /></button>
        <button type="button" className="icon-btn" aria-label="Menu"><EllipsisVertical size={20} /></button>
      </header>
      <ConnectionBanner state={connection} onRetry={retry} />
      <form className="chat__secret" onSubmit={(event) => { event.preventDefault(); setChatSecret(peer, secretDraft.trim()) }}>
        <label htmlFor="chat-secret">Shared secret</label>
        <input
          id="chat-secret" type="password" autoComplete="off" value={secretDraft}
          onChange={(event) => setSecretDrafts((prev) => ({ ...prev, [peer]: event.target.value }))}
          placeholder="Agree on a secret in person"
        />
        <button type="submit">Save</button>
        <small>{chatSecrets[peer] ? 'AES-256-GCM is enabled for this chat.' : 'Set the same secret on both phones to send encrypted messages.'}</small>
      </form>

      {status === 'loading' && messages.length === 0 && <StateView type="loading" title="Loading..." />}
      {status === 'error' && messages.length === 0 && (
        <StateView
          type="error" title="Couldn't load messages" subtitle="Check your connection and try again"
          actionLabel="Retry" onAction={() => reloadHistory(peer)}
        />
      )}
      {status === 'ready' && messages.length === 0 && (
        <StateView type="empty" title="No messages yet" subtitle="Say hi to start the conversation" />
      )}
      {messages.length > 0 && (
        <div className="chat__list">
          {messages.map((m) => (
            <Fragment key={m.id}>
              {marker?.messageId === m.id && <UnreadDivider count={marker.count} ref={dividerRef} />}
              <MessageBubble {...m} />
            </Fragment>
          ))}
          <div ref={bottomRef} />
        </div>
      )}
      {(status === 'ready' || messages.length > 0) && <InputBar disabled={!chatSecrets[peer]} onSend={(text) => sendMessage(peer, text)} />}
    </div>
  )
}
