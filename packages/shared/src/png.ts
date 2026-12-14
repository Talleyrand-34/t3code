const PNG_SIGNATURE = 0x89504e47;
const PNG_CHUNK = 0x0d0a1a0a;
const PNG_IHDR = 0x49484452;

/** The pixel size of a PNG, or zeroes when the bytes are not a PNG. */
export function pngDimensions(png: Uint8Array): { width: number; height: number } {
  if (png.length < 24) return { width: 0, height: 0 };
  const view = new DataView(png.buffer, png.byteOffset, png.byteLength);
  const isPng =
    view.getUint32(0) === PNG_SIGNATURE &&
    view.getUint32(4) === PNG_CHUNK &&
    view.getUint32(12) === PNG_IHDR;
  return isPng
    ? { width: view.getUint32(16), height: view.getUint32(20) }
    : { width: 0, height: 0 };
}
