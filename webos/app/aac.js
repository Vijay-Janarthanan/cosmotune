'use strict'

// M4A is a container and can carry ALAC or even MP3. Inspect the published
// bytes instead of inferring AAC from a URL, file extension or MIME type.
async function isAac(file) {
  const read = async (offset, count) => new DataView(await file.slice(offset, offset + count).arrayBuffer())
  const head = await read(0, 10)
  if (head.byteLength < 10) return false
  if (head.getUint32(4) !== 0x66747970) { // ftyp
    // Two complete ADTS frames, optionally preceded by a synchsafe ID3 tag.
    let at = 0
    if (head.getUint32(0) >>> 8 === 0x494433) {
      for (let i = 6; i < 10; i++) at = at * 128 + (head.getUint8(i) & 127)
      at += 10
    }
    for (let i = 0; i < 2; i++) {
      const frame = await read(at, 7)
      if (frame.byteLength < 7 || (frame.getUint16(0) & 0xfff6) !== 0xfff0 || (frame.getUint8(2) & 60) >= 52) return false
      const length = (frame.getUint32(3) >>> 13) & 8191
      at += length
      if (length <= 7 || at > file.size) return false
    }
    return true
  }

  // Skip media data without copying tens of MiB into another buffer.
  for (let i = 0, at = 0; i < 64 && at + 8 <= file.size; i++) {
    const header = await read(at, 8)
    const size = header.getUint32(0)
    if (size < 8 || at + size > file.size) return false
    if (header.getUint32(4) === 0x6d6f6f76) { // moov
      if (size > 8 * 1024 * 1024) return false
      const data = await read(at, size)
      const path = ['trak', 'mdia', 'minf', 'stbl', 'stsd', 'mp4a', 'esds']
      function scan(start, end, depth) {
        for (let pos = start; pos + 8 <= end;) {
          const length = data.getUint32(pos)
          if (length < 8 || pos + length > end) return false
          const name = String.fromCharCode(...new Uint8Array(data.buffer, pos + 4, 4))
          if (name === path[depth]) {
            if (name === 'esds') return aacDescriptor(data, pos + 12, pos + length)
            const skip = name === 'stsd' ? 8 : name === 'mp4a' ? 28 : 0
            if (scan(pos + 8 + skip, pos + length, depth + 1)) return true
          }
          pos += length
        }
        return false
      }
      return scan(8, size, 0)
    }
    at += size
  }
  return false
}

// MPEG-4 elementary stream descriptor. The mp4a sample entry alone can
// describe several codecs. Check the decoder config and audio object type.
function aacDescriptor(data, pos, end) {
  function descriptor(tag) {
    if (pos >= end || data.getUint8(pos++) !== tag) return false
    let length = 0
    for (let i = 0; i < 4 && pos < end; i++) {
      const next = data.getUint8(pos++)
      length = length * 128 + (next & 127)
      if (!(next & 128)) {
        if (pos + length > end) return false
        end = pos + length
        return true
      }
    }
    return false
  }
  if (!descriptor(3) || pos + 3 > end) return false
  const flags = data.getUint8(pos + 2)
  pos += 3
  if (flags & 128) pos += 2
  if ((flags & 64) && pos < end) pos += 1 + data.getUint8(pos)
  if (flags & 32) pos += 2
  if (!descriptor(4) || pos + 13 > end) return false
  const type = data.getUint8(pos)
  if ([0x66, 0x67, 0x68].includes(type)) return true
  pos += 13
  return type === 0x40 && descriptor(5) && pos + 2 <= end && [1, 2, 3, 4, 5, 29].includes(data.getUint8(pos) >>> 3)
}
