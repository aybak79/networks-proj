import { apiFetch } from './api'

// [{ friend, lastMessage, lastMessageId, lastFrom, timestamp, unread }], newest first
export const fetchConversations = () => apiFetch('/api/conversations')

// Every message between me and `peer` newer than `since`, oldest first
export const fetchHistory = (peer, since = 0) =>
    apiFetch(`/api/messages?with=${encodeURIComponent(peer)}&since=${since}`)

// Opening a chat: marks the friend's messages as read and tells the friend
export const markConversationRead = (peer) =>
    apiFetch(`/api/conversations/${encodeURIComponent(peer)}/read`, { method: 'POST' })

// Usernames containing `search`, never including me, A-Z. For the new-chat screen.
// limit = page size (the server allows 1 to 100), page starts at 0.
export const searchUsers = (search = '', { limit = 20, page = 0 } = {}) =>
    apiFetch(`/api/users?search=${encodeURIComponent(search)}&limit=${limit}&page=${page}`)

// Usernames connected right now over RAW or STOMP, e.g. ["alice", "bob"]
export const fetchPresence = () => apiFetch('/api/presence')

// Public endpoint, no login needed. For the metrics page.
export const fetchMetrics = () => apiFetch('/api/metrics', { auth: false })

// Messages sent to me since `since` (STOMP's version of RAW's JOIN/SYNC)
export const fetchSync = (since = 0) => apiFetch(`/api/sync?since=${since}`)