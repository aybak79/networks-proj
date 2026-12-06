import { useState } from 'react'
import { Send } from 'lucide-react'
import './InputBar.css'

// Phones have no Shift+Enter, so there Enter makes a new line and the button sends.
const isTouch = typeof window !== 'undefined' && window.matchMedia('(pointer: coarse)').matches

export default function InputBar({ onSend, disabled = false }) {
  const [text, setText] = useState('')

  function handleSubmit(e) {
    e.preventDefault()
    const trimmed = text.trim()
    if (!trimmed) return
    Promise.resolve(onSend(trimmed)).then((sent) => { if (sent !== false) setText('') })
  }

  // Laptop: Enter sends, Shift+Enter adds a new line.
  function handleKeyDown(e) {
    if (e.key === 'Enter' && !e.shiftKey && !isTouch && !e.nativeEvent.isComposing) {
      e.preventDefault()
      e.currentTarget.form.requestSubmit()
    }
  }

  return (
    <form className="inputbar" onSubmit={handleSubmit}>
      <textarea
        className="inputbar__field"
        value={text}
        onChange={(e) => setText(e.target.value)}
        onKeyDown={handleKeyDown}
        rows={Math.min(5, text.split('\n').length)}
        placeholder="Type a message"
        maxLength={1400}
        disabled={disabled}
      />
      <button className="inputbar__send" type="submit" aria-label="Send" disabled={disabled}><Send size={20} /></button>
    </form>
  )
}