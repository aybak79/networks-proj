import { gcm } from '@noble/ciphers/aes.js'
import { randomBytes } from '@noble/ciphers/utils.js'
import { pbkdf2Async } from '@noble/hashes/pbkdf2.js'
import { sha256 } from '@noble/hashes/sha2.js'

const PREFIX = 'E2E1:'
const NONCE_LENGTH = 12
const TAG_LENGTH = 16
const ITERATIONS = 210_000
const encoder = new TextEncoder()
const decoder = new TextDecoder()
// Cache the in-flight derivation as well as the result. This deduplicates PBKDF2
// when several history messages for the same chat decrypt at the same time.
const keyCache = new Map()

function pairSalt(username, peer) {
  return encoder.encode(`link-chat-v1:${[username, peer].sort().join(':')}`)
}

function deriveKey(secret, username, peer) {
  const names = [username, peer].sort()
  const id = JSON.stringify([secret, ...names])
  const cached = keyCache.get(id)
  if (cached) return cached

  const derivation = pbkdf2Async(sha256, encoder.encode(secret), pairSalt(username, peer), {
    c: ITERATIONS,
    dkLen: 32,
  })
  keyCache.set(id, derivation)
  derivation.catch(() => {
    if (keyCache.get(id) === derivation) keyCache.delete(id)
  })
  return derivation
}

export function isEncryptedBody(body) {
  return typeof body === 'string' && body.startsWith(PREFIX)
}

export async function encryptText(text, secret, username, peer) {
  const nonce = randomBytes(NONCE_LENGTH)
  const key = await deriveKey(secret, username, peer)
  const encrypted = gcm(key, nonce).encrypt(encoder.encode(text))
  const payload = new Uint8Array(nonce.length + encrypted.length)
  payload.set(nonce)
  payload.set(encrypted, nonce.length)
  let binary = ''
  for (const byte of payload) binary += String.fromCharCode(byte)
  return `${PREFIX}${btoa(binary)}`
}

export async function decryptText(body, secret, username, peer) {
  if (!isEncryptedBody(body) || !secret) return null
  try {
    const binary = atob(body.slice(PREFIX.length))
    const payload = Uint8Array.from(binary, (char) => char.charCodeAt(0))
    if (payload.length < NONCE_LENGTH + TAG_LENGTH) return null
    const key = await deriveKey(secret, username, peer)
    const plaintext = gcm(key, payload.subarray(0, NONCE_LENGTH)).decrypt(payload.subarray(NONCE_LENGTH))
    return decoder.decode(plaintext)
  } catch {
    return null
  }
}

