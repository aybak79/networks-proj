import './Avatar.css'

// The person-in-a-circle avatar. `presence` ('online' | 'offline' | null) adds the small status dot at the
// bottom right. The dot is a quarter of the avatar (48px avatar = 12px dot, 32px = 8px), as in Figma.
export default function Avatar({ size = 48, presence = null }) {
  const dot = Math.round(size / 4)
  return (
    <span className="avatar" style={{ width: size, height: size }}>
      <svg width={size} height={size} viewBox="0 0 24 24" aria-hidden="true">
        <path d="M12 2C6.48 2 2 6.48 2 12s4.48 10 10 10 10-4.48 10-10S17.52 2 12 2zm0 3c1.66 0 3 1.34 3 3s-1.34 3-3 3-3-1.34-3-3 1.34-3 3-3zm0 14.2c-2.5 0-4.71-1.28-6-3.22.03-1.99 4-3.08 6-3.08 1.99 0 5.97 1.09 6 3.08-1.29 1.94-3.5 3.22-6 3.22z" />
      </svg>
      {presence && (
        <span
          className={`avatar__dot avatar__dot--${presence}`}
          style={{ width: dot, height: dot, borderWidth: Math.max(1, dot / 6) }}
          title={presence}
        />
      )}
    </span>
  )
}
