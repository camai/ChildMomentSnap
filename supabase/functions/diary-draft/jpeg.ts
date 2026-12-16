const MAX_JPEG = 2 * 1024 * 1024;
// Android's 1536px downsampling can round up by one pixel for odd dimensions.
const MAX_EDGE = 1537;

// Android re-encodes the selected bitmap. Strip application and comment
// segments again at the network boundary, including EXIF, GPS, XMP and ICC.
// Accept a single JPEG only. Never forward a second file after the end marker.
export function sanitizedJpeg(encoded: unknown): string | null {
  if (
    typeof encoded !== "string" ||
    encoded.length > 4 * Math.ceil(MAX_JPEG / 3) ||
    encoded.length % 4 !== 0 || /[^A-Za-z0-9+/=]/.test(encoded)
  ) return null;
  let raw: string;
  try {
    raw = atob(encoded);
  } catch {
    return null;
  }
  if (raw.length > MAX_JPEG || !raw.startsWith("\xff\xd8")) return null;
  const byte = (i: number) => raw.charCodeAt(i);
  const short = (i: number) => (byte(i) << 8) | byte(i + 1);
  const clean = ["\xff\xd8"];
  let i = 2;
  let frame = false;
  let scan = false;
  while (i < raw.length) {
    const start = i;
    if (byte(i) !== 0xff) return null;
    while (byte(i) === 0xff) i++;
    const marker = byte(i++);
    if (marker === 0xd9) {
      return scan && i === raw.length
        ? btoa(clean.join("") + "\xff\xd9")
        : null;
    }
    if (i + 2 > raw.length) return null;
    const length = short(i);
    const end = i + length;
    if (length < 2 || end > raw.length) return null;
    if ((marker >= 0xe0 && marker <= 0xef) || marker === 0xfe) {
      i = end;
      continue;
    }
    if (marker === 0xc0 || marker === 0xc2) {
      if (frame || length < 11) return null;
      const height = short(i + 3);
      const width = short(i + 5);
      if (!height || !width || height > MAX_EDGE || width > MAX_EDGE) {
        return null;
      }
      frame = true;
    } else if (marker === 0xda) {
      if (!frame || length < 8) return null;
      scan = true;
    } else if (![0xc4, 0xdb, 0xdd].includes(marker)) {
      return null;
    }
    i = end;
    if (marker === 0xda) {
      // Entropy-coded scan data uses FF00 for a literal FF and FFD0..FFD7
      // for restart markers. A different marker starts the next segment.
      while (i < raw.length) {
        if (byte(i) !== 0xff) i++;
        else if (
          byte(i + 1) === 0 || (byte(i + 1) >= 0xd0 && byte(i + 1) <= 0xd7)
        ) i += 2;
        else break;
      }
      if (i === end) return null;
    }
    clean.push(raw.slice(start, i));
  }
  return null;
}
