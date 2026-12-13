/**
 * A random v4 UUID that also works over plain HTTP. `crypto.randomUUID` exists only in a secure context (HTTPS or
 * localhost), so on an http:// instance it is undefined and throws; `crypto.getRandomValues`, by contrast, is available
 * everywhere. We use `randomUUID` when it is there and otherwise build the UUID from random bytes, falling back to
 * `Math.random` only if no crypto is present at all (these ids are entity identifiers, not secrets).
 */
export function uuidv4(): string {
  const c: Crypto | undefined = globalThis.crypto;
  if (c && typeof c.randomUUID === 'function') {
    return c.randomUUID();
  }
  const bytes = new Uint8Array(16);
  if (c && typeof c.getRandomValues === 'function') {
    c.getRandomValues(bytes);
  } else {
    for (let i = 0; i < 16; i++) bytes[i] = Math.floor(Math.random() * 256);
  }
  bytes[6] = ((bytes[6] ?? 0) & 0x0f) | 0x40; // version 4
  bytes[8] = ((bytes[8] ?? 0) & 0x3f) | 0x80; // variant 10xx
  const hex = Array.from(bytes, (b) => b.toString(16).padStart(2, '0'));
  return `${hex.slice(0, 4).join('')}-${hex.slice(4, 6).join('')}-${hex.slice(6, 8).join('')}-${hex
    .slice(8, 10)
    .join('')}-${hex.slice(10, 16).join('')}`;
}
