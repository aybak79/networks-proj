import { Link } from 'react-router-dom'
import Avatar from './Avatar'
import './ConversationItem.css'

// `online` shows the green dot on the avatar (offline people get no dot in the list, as in Figma)
export default function ConversationItem({ id, name, lastMessage, time, unread, online = false }) {
  return (
    <Link to={`/chats/${encodeURIComponent(id)}`} className="convo">
      <Avatar presence={online ? 'online' : null} />
      <div className="convo__body">
        <span className="convo__name">{name}</span>
        <span className="convo__preview">{lastMessage}</span>
      </div>
      <div className="convo__meta">
        <span className="convo__time">{time}</span>
        {unread > 0 && <span className="convo__badge">{unread}</span>}
      </div>
    </Link>
  )
}