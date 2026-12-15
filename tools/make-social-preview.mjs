// Genera docs/social-preview.png (1280x640) para GitHub (Social Preview / og:image).
// Diseño oscuro con acentos cian→oro; incluye el logo real de la app.
// Uso:  node tools/make-social-preview.mjs [version] [subtitulo...]
// Requisitos: Node 18+ (usa node:zlib; sin dependencias externas).

import zlib from "node:zlib";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = path.resolve(path.dirname(fileURLToPath(import.meta.url)), "..");
const W = 1280;
const H = 640;
const VERSION = process.argv[2] || "v1.1.4";
const SUBTITLE = (process.argv.slice(3).join(" ") || "Reproductor para Android y Android TV").toUpperCase();
const TAGLINE = `APK DIRECTO · GITHUB RELEASES · ${VERSION}`;

// ---------------------------------------------------------------- canvas ---
const buf = Buffer.alloc(W * H * 4);

function setPx(x, y, r, g, b, a = 255) {
  if (x < 0 || y < 0 || x >= W || y >= H) return;
  const i = (y * W + x) * 4;
  if (a >= 255) {
    buf[i] = r; buf[i + 1] = g; buf[i + 2] = b; buf[i + 3] = 255;
  } else {
    const sa = a / 255;
    buf[i] = buf[i] * (1 - sa) + r * sa;
    buf[i + 1] = buf[i + 1] * (1 - sa) + g * sa;
    buf[i + 2] = buf[i + 2] * (1 - sa) + b * sa;
    buf[i + 3] = Math.max(buf[i + 3], a);
  }
}

function mix(c1, c2, t) {
  return [c1[0] + (c2[0] - c1[0]) * t, c1[1] + (c2[1] - c1[1]) * t, c1[2] + (c2[2] - c1[2]) * t];
}

const CYAN = [34, 211, 238];
const GOLD = [245, 197, 66];
const BG_TOP = [10, 13, 20];
const BG_BOT = [7, 9, 14];

// Fondo: degradado vertical + dos halos radiales suaves (cian abajo-izq, oro arriba-dcha).
function background() {
  for (let y = 0; y < H; y++) {
    for (let x = 0; x < W; x++) {
      let col = mix(BG_TOP, BG_BOT, y / H);
      // halo cian (abajo izquierda)
      const d1 = Math.hypot((x - 120) / 460, (y - (H + 60)) / 300);
      if (d1 < 1) {
        const s = (1 - d1) ** 2 * 0.32;
        col = mix(col, CYAN, s);
      }
      // halo oro (arriba derecha)
      const d2 = Math.hypot((x - (W - 80)) / 520, (y - (-40)) / 240);
      if (d2 < 1) {
        const s = (1 - d2) ** 2 * 0.22;
        col = mix(col, GOLD, s);
      }
      setPx(x, y, col[0], col[1], col[2], 255);
    }
  }
}

// ------------------------------------------------------------ decodificador ---
function decodePng(file) {
  const data = fs.readFileSync(file);
  let pos = 8; // firma PNG
  let width = 0, height = 0, bitDepth = 0, colorType = 0;
  const idat = [];
  while (pos < data.length) {
    const len = data.readUInt32BE(pos);
    const type = data.toString("ascii", pos + 4, pos + 8);
    const chunk = data.subarray(pos + 8, pos + 8 + len);
    if (type === "IHDR") {
      width = chunk.readUInt32BE(0);
      height = chunk.readUInt32BE(4);
      bitDepth = chunk[8];
      colorType = chunk[9];
    } else if (type === "IDAT") {
      idat.push(chunk);
    } else if (type === "IEND") break;
    pos += 12 + len;
  }
  if (bitDepth !== 8 || (colorType !== 6 && colorType !== 2)) {
    throw new Error(`PNG no soportado: bitDepth=${bitDepth} colorType=${colorType}`);
  }
  const channels = colorType === 6 ? 4 : 3;
  const stride = width * channels;
  const raw = zlib.inflateSync(Buffer.concat(idat));
  const out = Buffer.alloc(width * height * 4);
  const paeth = (a, b, c) => {
    const p = a + b - c, pa = Math.abs(p - a), pb = Math.abs(p - b), pc = Math.abs(p - c);
    return pa <= pb && pa <= pc ? a : pb <= pc ? b : c;
  };
  let rp = 0;
  for (let y = 0; y < height; y++) {
    const filter = raw[rp++];
    for (let i = 0; i < stride; i++) {
      const x = i % stride;
      const left = x >= channels ? out[(y * stride + i - channels)] + ((y * stride + i - channels) * 0) : 0;
      const cur = raw[rp + i];
      const up = y > 0 ? out[((y - 1) * stride) + i] : 0;
      const upLeft = y > 0 && x >= channels ? out[((y - 1) * stride) + i - channels] : 0;
      let v;
      switch (filter) {
        case 1: v = cur + left; break;
        case 2: v = cur + up; break;
        case 3: v = cur + ((left + up) >> 1); break;
        case 4: v = cur + paeth(left, up, upLeft); break;
        default: v = cur;
      }
      out[y * stride + i] = v & 0xff;
    }
    rp += stride;
  }
  return { width, height, channels, data: out };
}

// Dibuja una imagen RGBA escalada (nearest neighbour) con alfa.
function drawImage(img, dx, dy, dw, dh) {
  for (let y = 0; y < dh; y++) {
    const sy = Math.min(img.height - 1, Math.floor((y / dh) * img.height));
    for (let x = 0; x < dw; x++) {
      const sx = Math.min(img.width - 1, Math.floor((x / dw) * img.width));
      const si = (sy * img.width + sx) * img.channels;
      const a = img.channels === 4 ? img.data[si + 3] : 255;
      if (a === 0) continue;
      setPx(dx + x, dy + y, img.data[si], img.data[si + 1], img.data[si + 2], a);
    }
  }
}

// Anillo suave alrededor del logo (resplandor circular).
function glowRing(cx, cy, r, color, strength) {
  for (let y = Math.floor(cy - r); y <= cy + r; y++) {
    for (let x = Math.floor(cx - r); x <= cx + r; x++) {
      const d = Math.hypot(x - cx, y - cy);
      const ring = Math.exp(-((d - r * 0.92) ** 2) / (2 * (r * 0.09) ** 2));
      const a = ring * strength * 255;
      if (a > 1) setPx(x, y, color[0], color[1], color[2], a);
    }
  }
}

// ---------------------------------------------------------------- fuente 5x7 ---
const FONT = {
  A: ["01110","10001","10001","11111","10001","10001","10001"],
  B: ["11110","10001","10001","11110","10001","10001","11110"],
  C: ["01110","10001","10000","10000","10000","10001","01110"],
  D: ["11110","10001","10001","10001","10001","10001","11110"],
  E: ["11111","10000","10000","11110","10000","10000","11111"],
  F: ["11111","10000","10000","11110","10000","10000","10000"],
  G: ["01110","10001","10000","10111","10001","10001","01111"],
  H: ["10001","10001","10001","11111","10001","10001","10001"],
  I: ["01110","00100","00100","00100","00100","00100","01110"],
  J: ["00111","00010","00010","00010","00010","10010","01100"],
  K: ["10001","10010","10100","11000","10100","10010","10001"],
  L: ["10000","10000","10000","10000","10000","10000","11111"],
  M: ["10001","11011","10101","10101","10001","10001","10001"],
  N: ["10001","11001","11001","10101","10011","10011","10001"],
  O: ["01110","10001","10001","10001","10001","10001","01110"],
  P: ["11110","10001","10001","11110","10000","10000","10000"],
  Q: ["01110","10001","10001","10001","10101","10011","01101"],
  R: ["11110","10001","10001","11110","10100","10010","10001"],
  S: ["01111","10000","10000","01110","00001","00001","11110"],
  T: ["11111","00100","00100","00100","00100","00100","00100"],
  U: ["10001","10001","10001","10001","10001","10001","01110"],
  V: ["10001","10001","10001","10001","10001","01010","00100"],
  W: ["10001","10001","10001","10101","10101","11011","10001"],
  X: ["10001","10001","01010","00100","01010","10001","10001"],
  Y: ["10001","10001","01010","00100","00100","00100","00100"],
  Z: ["11111","00001","00010","00100","01000","10000","11111"],
  "0": ["01110","10011","10101","10101","11001","10001","01110"],
  "1": ["00100","01100","00100","00100","00100","00100","01110"],
  "2": ["01110","10001","00001","00010","00100","01000","11111"],
  "3": ["11111","00010","00100","00010","00001","10001","01110"],
  "4": ["00010","00110","01010","10010","11111","00010","00010"],
  "5": ["11111","10000","11110","00001","00001","10001","01110"],
  "6": ["00110","01000","10000","11110","10001","10001","01110"],
  "7": ["11111","00001","00010","00100","01000","01000","01000"],
  "8": ["01110","10001","10001","01110","10001","10001","01110"],
  "9": ["01110","10001","10001","01111","00001","00010","01100"],
  ".": ["00000","00000","00000","00000","00000","01100","01100"],
  "-": ["00000","00000","00000","11111","00000","00000","00000"],
  ":": ["00000","01100","01100","00000","01100","01100","00000"],
  "·": ["00000","00000","01100","01100","01100","00000","00000"],
  "/": ["00001","00010","00010","00100","01000","01000","10000"],
  " ": ["00000","00000","00000","00000","00000","00000","00000"],
};

const GLYPH_W = 5, GLYPH_H = 7;

function textWidth(text, scale) {
  return text.length * (GLYPH_W + 1) * scale - scale;
}

function drawText(text, x, y, scale, colorFn) {
  let cx = x;
  for (const ch of text.toUpperCase()) {
    const glyph = FONT[ch] || FONT[" "];
    for (let gy = 0; gy < GLYPH_H; gy++) {
      const row = glyph[gy];
      for (let gx = 0; gx < GLYPH_W; gx++) {
        if (row[gx] === "1") {
          const c = colorFn ? colorFn(cx + gx * scale, y + gy * scale) : [240, 245, 250];
          for (let py = 0; py < scale; py++) {
            for (let px = 0; px < scale; px++) {
              setPx(cx + gx * scale + px, y + gy * scale + py, c[0], c[1], c[2], 255);
            }
          }
        }
      }
    }
    cx += (GLYPH_W + 1) * scale;
  }
}

function pill(x, y, w, h, fill, alpha) {
  for (let py = 0; py < h; py++) {
    for (let px = 0; px < w; px++) {
      setPx(x + px, y + py, fill[0], fill[1], fill[2], alpha);
    }
  }
}

// ------------------------------------------------------------ codificar PNG ---
const CRC_TABLE = (() => {
  const t = new Uint32Array(256);
  for (let n = 0; n < 256; n++) {
    let c = n;
    for (let k = 0; k < 8; k++) c = c & 1 ? 0xedb88320 ^ (c >>> 1) : c >>> 1;
    t[n] = c >>> 0;
  }
  return t;
})();

function crc32(buf) {
  let c = 0xffffffff;
  for (const b of buf) c = CRC_TABLE[(c ^ b) & 0xff] ^ (c >>> 8);
  return (c ^ 0xffffffff) >>> 0;
}

function chunk(type, data) {
  const len = Buffer.alloc(4);
  len.writeUInt32BE(data.length, 0);
  const body = Buffer.concat([Buffer.from(type, "ascii"), data]);
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(crc32(body), 0);
  return Buffer.concat([len, body, crc]);
}

function encodePng(width, height, rgba) {
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(width, 0);
  ihdr.writeUInt32BE(height, 4);
  ihdr[8] = 8;  // bit depth
  ihdr[9] = 6;  // RGBA
  ihdr[10] = 0; // deflate
  ihdr[11] = 0; // filtro adaptativo
  ihdr[12] = 0; // sin entrelazado
  const stride = width * 4;
  const raw = Buffer.alloc((stride + 1) * height);
  for (let y = 0; y < height; y++) {
    raw[y * (stride + 1)] = 0;
    rgba.copy(raw, y * (stride + 1) + 1, y * stride, (y + 1) * stride);
  }
  return Buffer.concat([
    Buffer.from([0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a]),
    chunk("IHDR", ihdr),
    chunk("IDAT", zlib.deflateSync(raw, { level: 9 })),
    chunk("IEND", Buffer.alloc(0)),
  ]);
}

// ------------------------------------------------------------------ montaje ---
const logo = decodePng(path.join(ROOT, "docs", "logo.png"));

background();

// Barra superior decorativa cian→oro (muy tenue).
for (let x = 0; x < W; x++) {
  const c = mix(CYAN, GOLD, x / W);
  for (let y = 0; y < 3; y++) setPx(x, y, c[0], c[1], c[2], 255);
}

// Logo centrado arriba con anillo de resplandor.
const logoSize = 150;
const logoX = (W - logoSize) / 2;
const logoY = 78;
glowRing(W / 2, logoY + logoSize / 2, logoSize / 2 + 26, CYAN, 0.16);
drawImage(logo, logoX, logoY, logoSize, logoSize);

// Título principal.
const title = "STREAMNEXT";
const titleScale = 11;
const titleW = textWidth(title, titleScale);
drawText(title, (W - titleW) / 2, 264, titleScale,
  (px) => mix(CYAN, GOLD, Math.max(0, Math.min(1, px / W))));

// Línea divisoria degradada bajo el título.
{
  const lineW = 420;
  for (let x = (W - lineW) / 2; x < (W + lineW) / 2; x++) {
    const c = mix(CYAN, GOLD, (x - (W - lineW) / 2) / lineW);
    for (let y = 0; y < 2; y++) setPx(x, 380 + y, c[0], c[1], c[2], 255);
  }
}

// Subtítulo y línea de release.
const subScale = 4;
const subW = textWidth(SUBTITLE, subScale);
drawText(SUBTITLE, (W - subW) / 2, 404, subScale, () => [214, 224, 236]);

const tagScale = 3;
const tagW = textWidth(TAGLINE, tagScale);
const pillW = tagW + 64;
const pillX = (W - pillW) / 2;
pill(pillX, 508, pillW, 46, [20, 26, 36], 255);
for (let x = pillX; x < pillX + pillW; x++) {
  const c = mix(CYAN, GOLD, (x - pillX) / pillW);
  setPx(x, 508, c[0], c[1], c[2], 255);
  setPx(x, 553, c[0], c[1], c[2], 255);
}
drawText(TAGLINE, pillX + 32, 521, tagScale, () => [245, 250, 255]);

const out = encodePng(W, H, buf);
const outPath = path.join(ROOT, "docs", "social-preview.png");
fs.writeFileSync(outPath, out);
console.log(`OK ${outPath} (${out.length} bytes) — ${VERSION} | ${SUBTITLE}`);