import './UnreadDivider.css'

// "-------- 3 unread messages --------" placed above the first message you had not read yet
export default function UnreadDivider({ count, ref }) {
  return (
    <div className="unread" ref={ref} role="separator">
      <span className="unread__line" />
      <span className="unread__label">{count} unread {count === 1 ? 'message' : 'messages'}</span>
      <span className="unread__line" />
    </div>
  )
}
