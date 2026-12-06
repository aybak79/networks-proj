import { useState } from 'react'
import { Send } from 'lucide-react'
import './InputBar.css'

export default function InputBar({ onSend, disabled = false }) {
  const [text, setText] = useState('')

  function handleSubmit(e) {
    e.preventDefault()
    const trimmed = text.trim()
    if (!trimmed) return
    Promise.resolve(onSend(trimmed)).then((sent) => { if (sent !== false) setText('') })
  }

  return (
    <form className="inputbar" onSubmit={handleSubmit}>
      <input
        className="inputbar__field"
        value={text}
        onChange={(e) => setText(e.target.value)}
        placeholder="Type a message"
        maxLength={1400}
        disabled={disabled}
      />
      <button className="inputbar__send" type="submit" aria-label="Send" disabled={disabled}><Send size={20} /></button>
    </form>
  )
}
