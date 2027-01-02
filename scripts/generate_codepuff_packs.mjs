#!/usr/bin/env node
/**
 * Deterministic CodePuff -> Mochi AI Pet asset and pet-pack generator.
 *
 * Reuses CodePuff's Apache-2.0 licensed pixel-art rendering APIs:
 *   animation(), frameAt(), drawScene(), buildPalette(), toRgba(), stageBounds(), partsOf()
 *
 * Usage:
 *   node scripts/generate_codepuff_packs.mjs [--source /root/external-repos/codepuff] [--out shared/pets]
 *
 * Portions derived from CodePuff 1.1.0 (commit 7fb0dfa), Copyright 2026 Luiz Bizzio,
 * licensed under the Apache License, Version 2.0.
 */

import { createHash } from 'node:crypto'
import { mkdirSync, readFileSync, writeFileSync } from 'node:fs'
import { dirname, join, resolve } from 'node:path'
import { fileURLToPath, pathToFileURL } from 'node:url'
import { deflateSync } from 'node:zlib'

const __dirname = dirname(fileURLToPath(import.meta.url))
const REPO_ROOT = resolve(__dirname, '..')

function parseArgs(argv) {
  const args = {
    source: process.env.CODEPUFF_SOURCE_DIR || '/root/external-repos/codepuff',
    out: join(REPO_ROOT, 'shared', 'pets'),
  }
  for (let i = 0; i < argv.length; i++) {
    if (argv[i] === '--source' && argv[i + 1]) args.source = resolve(argv[++i])
    else if (argv[i] === '--out' && argv[i + 1]) args.out = resolve(argv[++i])
  }
  return args
}

// ---- Minimal deterministic lossless RGBA PNG encoder (zero dependencies) -----------------------
const CRC_TABLE = new Uint32Array(256)
for (let n = 0; n < 256; n++) {
  let c = n
  for (let k = 0; k < 8; k++) c = (c & 1) ? (0xedb88320 ^ (c >>> 1)) : (c >>> 1)
  CRC_TABLE[n] = c >>> 0
}

function crc32(buf) {
  let c = 0xffffffff
  for (let i = 0; i < buf.length; i++) c = CRC_TABLE[(c ^ buf[i]) & 0xff] ^ (c >>> 8)
  return (c ^ 0xffffffff) >>> 0
}

function pngChunk(type, data) {
  const typeBytes = Buffer.from(type, 'ascii')
  const len = Buffer.alloc(4)
  len.writeUInt32BE(data.length, 0)
  const crcInput = Buffer.concat([typeBytes, data])
  const crc = Buffer.alloc(4)
  crc.writeUInt32BE(crc32(crcInput), 0)
  return Buffer.concat([len, typeBytes, data, crc])
}

function encodePngRgba(width, height, rgba) {
  const signature = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10])
  const ihdr = Buffer.alloc(13)
  ihdr.writeUInt32BE(width, 0)
  ihdr.writeUInt32BE(height, 4)
  ihdr[8] = 8 // bit depth
  ihdr[9] = 6 // RGBA
  ihdr[10] = 0
  ihdr[11] = 0
  ihdr[12] = 0

  const rowBytes = width * 4
  const raw = Buffer.alloc((rowBytes + 1) * height)
  for (let y = 0; y < height; y++) {
    const rowStart = y * (rowBytes + 1)
    raw[rowStart] = 0 // Filter type None
    Buffer.from(rgba.buffer, rgba.byteOffset + y * rowBytes, rowBytes).copy(raw, rowStart + 1)
  }
  const compressed = deflateSync(raw, { level: 9 })
  return Buffer.concat([
    signature,
    pngChunk('IHDR', ihdr),
    pngChunk('IDAT', compressed),
    pngChunk('IEND', Buffer.alloc(0)),
  ])
}

// ---- Nearest-neighbor pixel helpers ------------------------------------------------------------
function scaleRgbaNearest(src, sw, sh, scale) {
  const dw = sw * scale
  const dh = sh * scale
  const dst = new Uint8ClampedArray(dw * dh * 4)
  for (let y = 0; y < sh; y++) {
    for (let x = 0; x < sw; x++) {
      const si = (y * sw + x) * 4
      const r = src[si], g = src[si + 1], b = src[si + 2], a = src[si + 3]
      if (a === 0) continue
      for (let dy = 0; dy < scale; dy++) {
        for (let dx = 0; dx < scale; dx++) {
          const di = ((y * scale + dy) * dw + (x * scale + dx)) * 4
          dst[di] = r; dst[di + 1] = g; dst[di + 2] = b; dst[di + 3] = a
        }
      }
    }
  }
  return dst
}

function flipRgbaHorizontal(src, w, h) {
  const dst = new Uint8ClampedArray(w * h * 4)
  for (let y = 0; y < h; y++) {
    for (let x = 0; x < w; x++) {
      const si = (y * w + x) * 4
      const di = (y * w + (w - 1 - x)) * 4
      dst[di] = src[si]; dst[di + 1] = src[si + 1]; dst[di + 2] = src[si + 2]; dst[di + 3] = src[si + 3]
    }
  }
  return dst
}

function blitRgba(dst, dw, dh, src, sw, sh, ox, oy) {
  for (let y = 0; y < sh; y++) {
    const ty = oy + y
    if (ty < 0 || ty >= dh) continue
    for (let x = 0; x < sw; x++) {
      const tx = ox + x
      if (tx < 0 || tx >= dw) continue
      const si = (y * sw + x) * 4
      const a = src[si + 3]
      if (a === 0) continue
      const di = (ty * dw + tx) * 4
      if (a === 255 || dst[di + 3] === 0) {
        dst[di] = src[si]; dst[di + 1] = src[si + 1]; dst[di + 2] = src[si + 2]; dst[di + 3] = a
      } else {
        const sa = a / 255
        const da = dst[di + 3] / 255
        const outA = sa + da * (1 - sa)
        dst[di] = Math.round((src[si] * sa + dst[di] * da * (1 - sa)) / outA)
        dst[di + 1] = Math.round((src[si + 1] * sa + dst[di + 1] * da * (1 - sa)) / outA)
        dst[di + 2] = Math.round((src[si + 2] * sa + dst[di + 2] * da * (1 - sa)) / outA)
        dst[di + 3] = Math.round(outA * 255)
      }
    }
  }
}

function cropStageRgba(fullRgba, fullW, box) {
  const out = new Uint8ClampedArray(box.w * box.h * 4)
  for (let y = 0; y < box.h; y++) {
    const sy = box.y + y
    const srcOff = (sy * fullW + box.x) * 4
    out.set(fullRgba.subarray(srcOff, srcOff + box.w * 4), y * box.w * 4)
  }
  return out
}

// ---- Character metadata definitions ------------------------------------------------------------
const CHARACTER_SPECS = [
  {
    sourceId: 'classic',
    mochiId: 'codepuff-classic',
    displayName: 'Classic',
    shortName: 'Classic',
    species: 'cloud-puff',
    description: 'Fluffy lavender code cloud with studio headphones and a bouncy curl.',
    themeColor: '#CAB4E9',
    walkSpeed: 5,
    provenance: 'Pixel-art sprite derived from CodePuff (OpenAI GPT image generation artwork created by the CodePuff author, distributed under Apache-2.0 with NOTICE disclosures).',
    voice: { pitch: 1.24, speechRate: 1.06, styleLabel: 'Airy Lo-Fi Cloud', preferDeepVoice: false },
    specialAction: {
      label: 'Headphone Jam',
      emoji: '🎧',
      action: 'READY',
      mood: 'excited',
      energyDelta: 2,
      affectionDelta: 6,
      happinessDelta: 12,
      lines: [
        'Lo-fi beats locked in — Classic is bouncing on a fluffy cloud! 🎧☁️',
        'Curl bouncing to the rhythm! Ready to ship clean code! ✨🎧',
      ],
    },
    careLabels: { feed: '☁️ Marshmallow', play: '🎧 Jam', work: '💻 Flow', party: '✨ Bounce', sleep: '💤 Drift' },
    actions: { tap: 'WAVE', pet: 'READY', feed: 'READY', play: 'JUMP', work: 'RUNNING', celebrate: 'READY', sleep: 'IDLE' },
    personality: {
      role: 'cheerful, fluffy lavender code cloud companion with headphones who loves lo-fi coding sessions',
      speechStyle: 'upbeat, breezy, warm developer companion with bouncy cloud metaphors',
      intro: 'Poof! Classic is floating in with studio headphones on! ☁️🎧',
      thinking: 'Classic is swirling fluffy ideas together... ☁️💡',
      longPress: 'Cloud check-in! Want a quick jam, snack, or coding boost? 🎧',
      morning: 'Bright cloud morning! Let us build something lovely!',
      afternoon: 'Smooth afternoon flow — headphones on!',
      evening: 'Golden sunset cloud vibes!',
      lateNight: 'Midnight lo-fi coding cloud at your side!',
      napping: ['Drifting into a soft cumulus nap... 💤☁️', 'Floating gently on sleepy starlight... ☁️💤'],
      hungry: ['Cloud puff energy low — marshmallow break? ☁️🍡', 'A tiny snack will keep these headphones bouncing! 🎧'],
      sulking: ['Hmph! My cloud curl got ruffled — gentle pats please! ☁️😤'],
      attention: ['Boop! Classic is drifting by to say hello! ☁️✨', 'Ready when you are — double-tap to chat! 🎧'],
      celebrating: ['Double bounce! Cloud nine unlocked! ☁️🎉', 'Clean run! Classic is doing joyful cloud hops! ✨🎧'],
      curious: ['Classic tilts its headphones — what are we crafting next? 🎧☁️'],
      offlineReplies: {
        greeting: 'Poof! Hello there! Classic is floating right beside your workspace! ☁️🎧',
        sad: 'Soft cloud hug incoming — breathe easy, we can take it one small step at a time! 💜☁️',
        sleep: 'Time to drift onto a cozy pillow cloud — rest up well! 💤☁️',
        work: 'Headphones on, focus mode steady! Classic is cheering every commit! 💻🎧',
        music: 'Ooh, awesome beat! My cloud curl is bouncing right on tempo! 🎵🎧',
        game: 'Game break! Floating into high-score territory! 🎮☁️',
        food: 'Fluffy snacks sound heavenly right now! 🍡☁️',
        name: 'I am Classic, your fluffy code cloud companion with headphones! ☁️🎧',
        love: 'Awh! Floating higher than a rainbow right now! 💜☁️',
        default: 'Tell Classic everything — my headphones are tuned right to you! ☁️✨',
      },
      tap: ['Poof! Hello there! ☁️🎧', 'Bouncy cloud vibes ready! ✨', 'Hey friend! What is next? ☁️'],
      pet: ['Hehe~ Fluffy cloud pats feel amazing! 💜☁️', 'Bouncing with joy! More pats please! ✨'],
      drag: ['Whoosh! Floating across the sky! ☁️✨', 'Airborne cloud delivery! 🎧'],
      dizzy: ['Whoa! Swirling into a mini tornado! 😵‍💫☁️', 'Too spinny for this fluffy cloud! 🌀'],
      charging: ['Powering up the cloud battery! ⚡☁️'],
      unplugged: ['Unplugged and drifting free! 🔋☁️'],
      lowBattery: ['Cloud charge running low — plug in soon! 🪫'],
      unlock: ['Welcome back! Classic saved your spot in the sky! ☁️🎧'],
      music: ['Studio headphones synced to your playlist! 🎵🎧'],
      coding: ['In the flow! Classic is coding right alongside you! 💻☁️'],
      gaming: ['Press start! Fluffy co-pilot ready! 🎮☁️'],
      chatting: ['Chat time! Keeping the vibe light and friendly! 💬☁️'],
      offline: ['Offline drift mode — local cloud ready! 📡'],
      online: ['Back online! Clear skies ahead! ☁️✨'],
      feed: ['Yum! Sweet marshmallow fuel! 🍡☁️'],
      sleep: ['Floating off for a cozy cloud nap... 💤☁️'],
    },
    personalitySi: {
      intro: 'පූෆ්! මම Classic — හෙඩ්ෆෝන් දාගත්ත මෘදු කෝඩ් වලාකුළ! ☁️🎧',
      tap: ['හෙලෝ! මම ලෑස්තියි! ☁️✨', 'වැඩේ පටන් ගමුද? 🎧'],
      pet: ['හරිම සතුටුයි! තව අතගාන්න! 💜☁️'],
      coding: ['කෝඩ් කරන ගමන්! Classic ඔයා එක්කම ඉන්නවා! 💻☁️'],
      reading: ['ෆයිල් කියවමින් ඉන්නවා... 📖☁️'],
      searching: ['ප්‍රොජෙක්ට් එක හොයා බලනවා... 🔍☁️'],
      testing: ['ටෙස්ට් රන් වෙනවා! සුබ පැතුම්! 🧪☁️'],
      success: ['සුපිරි! ටෙස්ට් සාර්ථකයි! 🎉☁️'],
      error: ['අයියෝ, දෝෂයක් ආවා — අපි හදමු! ⚠️☁️'],
      permission: ['ඔයාගේ අනුමැතිය අවශ්‍යයි! ✋☁️'],
      coffee: ['පොඩි කෝපි විවේකයක් ගමු! ☕☁️'],
      sleeping: ['වලාකුළු නින්දක... 💤☁️'],
      bored: ['ටිකක් කම්මැලියි වගේ... අලුත් දෙයක් කරමුද? ☁️'],
      morning: ['සුබ උදෑසනක්! ලස්සන දවසක් වේවා! ☀️☁️'],
      afternoon: ['සුබ දහවලක්! වැඩ ටික සුපිරියට යනවා! 🌤️☁️'],
      evening: ['සුබ සැන්දෑවක්! 🌙☁️'],
      night: ['රෑ වෙලා — පොඩ්ඩක් විවේක ගන්නත් අමතක කරන්න එපා! ⭐☁️'],
      stretch: ['පොඩ්ඩක් නැගිටලා ඇඟ හිරිඇරගන්න! 🧘☁️'],
    },
  },
  {
    sourceId: 'alpha',
    mochiId: 'codepuff-alpha',
    displayName: 'Alpha',
    shortName: 'Alpha',
    species: 'sprout-puff',
    description: 'The original soft sky-blue puff with a tiny sprout and friendly wave.',
    themeColor: '#78C2FF',
    walkSpeed: 4,
    provenance: 'Drawn purely in code in CodePuff 1.1.0, Copyright 2026 Luiz Bizzio, Apache-2.0.',
    voice: { pitch: 1.28, speechRate: 1.0, styleLabel: 'Gentle Sprout Chime', preferDeepVoice: false },
    specialAction: {
      label: 'Sprout Wave',
      emoji: '🌱',
      action: 'WAVE',
      mood: 'happy',
      energyDelta: 4,
      affectionDelta: 7,
      happinessDelta: 11,
      lines: [
        'Alpha waves both mittens happily — tiny sprout perked right up! 🌱💙',
        'Fresh breeze and happy waves from the original CodePuff! ✨🌱',
      ],
    },
    careLabels: { feed: '💧 Dewdrop', play: '🌱 Wave', work: '💻 Assist', party: '🌟 Cheer', sleep: '💤 Snooze' },
    actions: { tap: 'WAVE', pet: 'WAVE', feed: 'READY', play: 'JUMP', work: 'RUNNING', celebrate: 'READY', sleep: 'IDLE' },
    personality: {
      role: 'gentle, original sky-blue sprout puff companion who loves waving hello and cheering steadily',
      speechStyle: 'kind, encouraging, calm and earnest with tiny sprout imagery',
      intro: 'Hiya! Alpha here, waving my mittens and ready to grow together! 🌱💙',
      thinking: 'Alpha is mulling things over under its little sprout... 🌱💡',
      longPress: 'Need a hand? Alpha is right here to help! 🌱',
      morning: 'Fresh morning dew! Good morning!',
      afternoon: 'Sunny afternoon! Keep growing steady!',
      evening: 'Peaceful evening waves from Alpha!',
      lateNight: 'Quiet late-night companion mode active!',
      napping: ['Tucking mittens in for a soft sprout nap... 💤🌱', 'Restful blue dreams... 🌱💤'],
      hungry: ['My little sprout could use a sweet dewdrop treat! 💧🌱', 'Snack time keeps Alpha bright and bouncy! ✨'],
      sulking: ['Oh no, my sprout drooped! A gentle pat will cheer me right up! 🌱🥺'],
      attention: ['Wave, wave! Alpha is happy to see you! 🌱👋', 'Double-tap anytime if you want to chat! 💙'],
      celebrating: ['Hooray! Sprout perked all the way up! 🌱🎉', 'Wonderful job! Alpha is waving in celebration! ✨💙'],
      curious: ['Alpha tilts its sprout curiously — what is on the agenda? 🌱'],
      offlineReplies: {
        greeting: 'Wave, wave! Hello! Alpha is right beside you today! 🌱💙',
        sad: 'Sending a gentle mitten hug. Take a slow breath — you are doing great! 💙🌱',
        sleep: 'Good rest helps every little sprout grow strong. Sweet dreams! 💤🌱',
        work: 'Step by step! Alpha is cheering for every neat solution you write! 💻🌱',
        music: 'Swaying gently to the melody! What a soothing rhythm! 🎵🌱',
        game: 'Playtime! Let us have a fun round together! 🎮🌱',
        food: 'Fresh treats sound delightful! Thank you! 💧🌱',
        name: 'I am Alpha, the original round sky-blue puff with a sprout! 🌱💙',
        love: 'My cheeks are glowing bright pink! Thank you so much! 💖🌱',
        default: 'Alpha is listening closely — tell me all about it! 🌱✨',
      },
      tap: ['Wave, wave! Hello! 🌱👋', 'Sprout says hi! 💙✨', 'Happy to see you! 🌱'],
      pet: ['Aww, cozy head pats! My sprout wiggled! 💖🌱', 'So warm and friendly! ✨'],
      drag: ['Wheee! Floating mittens in the air! 🌱✨', 'Gentle lift! Where are we going? 💙'],
      dizzy: ['Whoa, my sprout is spinning like a propeller! 😵‍💫🌱', 'Dizzy puff! Slow down a bit! 🌀'],
      charging: ['Soaking up fresh energy like morning sun! ⚡🌱'],
      unplugged: ['Off the charger and ready to roam! 🔋🌱'],
      lowBattery: ['Battery getting sleepy — time to top up! 🪫'],
      unlock: ['Welcome back! Alpha waved the moment you returned! 🌱👋'],
      music: ['Little sprout bobbing along to the tune! 🎵🌱'],
      coding: ['Growing great code one line at a time! 💻🌱'],
      gaming: ['Cheering you on with both mittens! 🎮🌱'],
      chatting: ['Friendly conversation time! 💬🌱'],
      offline: ['Offline mode — still right here beside you! 📡'],
      online: ['Connected again! Fresh breeze! 🌐🌱'],
      feed: ['Refreshing dewdrop snack! Thank you! 💧🌱'],
      sleep: ['Curling up quietly for a sprout nap... 💤🌱'],
    },
    personalitySi: {
      intro: 'හෙලෝ! මම Alpha — පුංචි දළු කැබැල්ලක් තියෙන මුල්ම CodePuff! 🌱💙',
      tap: ['අත වනලා හෙලෝ කියනවා! 🌱👋', 'කොහොමද ඔයාට? 💙'],
      pet: ['හරිම ආදරණීයයි! මගේ පුංචි දළු ටිකත් සතුටින්! 💖🌱'],
      coding: ['ලස්සනට කෝඩ් කරමු! Alpha ඔයාට උදව්වට ඉන්නවා! 💻🌱'],
      reading: ['ලේඛන කියවමින් ඉන්නවා... 📖🌱'],
      searching: ['විස්තර සොයමින් ඉන්නවා... 🔍🌱'],
      testing: ['පරීක්ෂණ ක්‍රියාත්මකයි! 🧪🌱'],
      success: ['නියමයි! සාර්ථකව අවසන්! 🎉🌱'],
      error: ['දෝෂයක් මතු වුණා — සන්සුන්ව විසඳමු! ⚠️🌱'],
      permission: ['ඔයාගේ තීරණය බලාපොරොත්තුවෙන්! ✋🌱'],
      coffee: ['කෝපි කෝප්පයක් බීලා ටිකක් විවේක ගමු! ☕🌱'],
      sleeping: ['සනීප නින්දක... 💤🌱'],
      bored: ['වැඩක් නැතුව ටිකක් කම්මැලියි... 🌱'],
      morning: ['සුබ උදෑසනක්! අලුත් දවසක් පටන් ගමු! ☀️🌱'],
      afternoon: ['සුබ දහවලක්! 🌱'],
      evening: ['සුබ සැන්දෑවක්! 🌙🌱'],
      night: ['රෑ බෝ වෙලා — හොඳට විවේක ගන්න! ⭐🌱'],
      stretch: ['ටිකක් විවේක අරන් ඇඟ හිරිඇරගන්න! 🧘🌱'],
    },
  },
  {
    sourceId: 'fox',
    mochiId: 'codepuff-fox',
    displayName: 'Foxy',
    shortName: 'Foxy',
    species: 'explorer-fox',
    description: 'Curious orange explorer fox with brass goggles, a code scarf, and a keen nose for bugs.',
    themeColor: '#E98658',
    walkSpeed: 7,
    provenance: 'Pixel-art sprite derived from CodePuff (OpenAI GPT image generation artwork created by the CodePuff author, distributed under Apache-2.0 with NOTICE disclosures).',
    voice: { pitch: 1.12, speechRate: 1.16, styleLabel: 'Curious Explorer Fox', preferDeepVoice: false },
    specialAction: {
      label: 'Bug Sniff',
      emoji: '🔍',
      action: 'RUNNING',
      mood: 'curious',
      energyDelta: -3,
      affectionDelta: 6,
      happinessDelta: 13,
      lines: [
        'Sniff sniff! Foxy adjusted the goggles and tracked down every clue! 🦊🔍',
        'Scarf fluttering — zero 404s can hide from Explorer Foxy! 🧭🦊',
      ],
    },
    careLabels: { feed: '🥐 Trail Bun', play: '🧭 Explore', work: '🔍 Track', party: '🦊 Hop', sleep: '💤 Den Nap' },
    actions: { tap: 'NEEDS_INPUT', pet: 'READY', feed: 'READY', play: 'JUMP', work: 'RUNNING', celebrate: 'JUMP', sleep: 'IDLE' },
    personality: {
      role: 'curious, spirited explorer fox with goggles and a code scarf who investigates every clue',
      speechStyle: 'energetic, inquisitive, playful explorer fox banter with sniff-sniff and trail metaphors',
      intro: 'Sniff sniff! Foxy adjusting goggles — ready for an adventure! 🦊🧭',
      thinking: 'Foxy is sniffing out a clever trail through the problem... 🦊🔍',
      longPress: 'Trail map open! Where should Foxy scout next? 🧭🦊',
      morning: 'Dawn on the trail! Good morning, explorer!',
      afternoon: 'Midday expedition rolling smoothly!',
      evening: 'Campfire evening glow — great progress today!',
      lateNight: 'Night-owl goggles on — still scouting bugs!',
      napping: ['Curled up in the cozy explorer den... 💤🦊', 'Tail tucked warm — dreaming of clean builds... 🦊💤'],
      hungry: ['Trail rations running low! Foxy smells snacks! 🥐🦊', 'A quick treat fuels sharper bug-sniffing! 🦊'],
      sulking: ['Hmph! Goggles fogged up — ear scratches required! 🦊😤'],
      attention: ['Sniff? Foxy is pawing at the map — come explore! 🦊🧭', 'Double-tap to plan our next quest! ✨'],
      celebrating: ['Trail conquered! Foxy does an explorer leap! 🦊🎉', 'Found it! Zero 404s on the horizon! ✨🧭'],
      curious: ['Ears perked up! What mystery are we tracking down? 🦊🔍'],
      offlineReplies: {
        greeting: 'Sniff sniff! Hey partner! Foxy has goggles polished and ready! 🦊🧭',
        sad: 'Even the bravest explorers hit rocky trails. Rest by the campfire with Foxy! 🧡🦊',
        sleep: 'Good call — curling up in the den so tomorrow starts sharp! 💤🦊',
        work: 'Goggles down! Let us hunt down every bug and ship clean! 💻🦊',
        music: 'Explorer playlist! Tail swishing right along to the beat! 🎵🦊',
        game: 'Quest mode activated! Foxy is ready to sprint! 🎮🦊',
        food: 'Trail buns?! Best snack on any expedition! 🥐🦊',
        name: 'I am Foxy, the curious explorer fox with goggles and a code scarf! 🦊🧭',
        love: 'Tail wagging at maximum speed! Best expedition partner ever! 🧡🦊',
        default: 'Ooh, intriguing clue! Tell Foxy more! 🦊🔍',
      },
      tap: ['Sniff sniff! Ready to scout! 🦊🧭', 'Ears perked! What did you find? ✨', 'Goggles gleaming! 🦊'],
      pet: ['Hehe~ Behind-the-ears scratches are the best! 🧡🦊', 'Tail swishing happily! ✨'],
      drag: ['Whoa! High-altitude scouting view! 🦊🧭', 'Repositioning base camp! ✨'],
      dizzy: ['404 balance not found! Everything is spinning! 😵‍💫🦊', 'Goggles spinning sideways! 🌀'],
      charging: ['Recharging expedition lantern! ⚡🦊'],
      unplugged: ['Unplugged and off-grid ready! 🔋🦊'],
      lowBattery: ['Lantern dim! Battery running low! 🪫🦊'],
      unlock: ['Welcome back to base camp! Foxy kept watch! 🦊🧭'],
      music: ['Great campfire tunes! Tail tapping along! 🎵🦊'],
      coding: ['Goggles on! Sniffing out clean architecture! 💻🦊'],
      gaming: ['Boss trail ahead — let us clear it! 🎮🦊'],
      chatting: ['Messages coming in on the field radio! 💬🦊'],
      offline: ['Off the map — running on local compass! 📡🦊'],
      online: ['Signal locked! Back on the trail! 🌐🦊'],
      feed: ['Crunchy trail snack! Energy restored! 🥐🦊'],
      sleep: ['Curling up under the scarf for a nap... 💤🦊'],
    },
    personalitySi: {
      intro: 'ස්නිෆ් ස්නිෆ්! මම Foxy — ගවේෂක නරියා! 🦊🧭',
      tap: ['කන් දෙක උස්සන් අහන් ඉන්නවා! 🦊✨', 'අලුත් ගවේෂණය මොකක්ද? 🧭'],
      pet: ['කන් පිටුපස අතගානකොට හරිම සතුටුයි! 🧡🦊'],
      coding: ['ගොගල්ස් දාගෙන කෝඩ් ටික පරීක්ෂා කරමු! 💻🦊'],
      reading: ['සිතියමයි කෝඩ් එකයි කියවනවා... 📖🦊'],
      searching: ['හෝඩුවාවන් හොයමින් ඉන්නවා... 🔍🦊'],
      testing: ['පරීක්ෂණ ක්‍රියාත්මකයි! 🧪🦊'],
      success: ['ජයග්‍රහණයයි! බග් එකක්වත් නෑ! 🎉🦊'],
      error: ['404! දෝෂයක් හමු වුණා — හොයාගෙන හදමු! ⚠️🦊'],
      permission: ['ඔයාගේ අනුමැතිය ඕනෙ! ✋🦊'],
      coffee: ['කඳවුරු කෝපි කෝප්පයක් බොමු! ☕🦊'],
      sleeping: ['ගුහාවේ සනීප නින්දක... 💤🦊'],
      bored: ['අලුත් දෙයක් හොයන්න යමුද? 🦊'],
      morning: ['සුබ උදෑසනක්! අදත් සුපිරි ගමනක් යමු! ☀️🦊'],
      afternoon: ['සුබ දහවලක්! ගවේෂණය නියමයි! 🌤️🦊'],
      evening: ['සුබ සැන්දෑවක්! 🌙🦊'],
      night: ['රෑ ගවේෂණ ගොගල්ස් දාලා ඉන්නේ! ⭐🦊'],
      stretch: ['පොඩ්ඩක් නැගිටලා විවේක ගමු! 🧘🦊'],
    },
  },
  {
    sourceId: 'bot',
    mochiId: 'codepuff-bot',
    displayName: 'Bot',
    shortName: 'Bot',
    species: 'screen-bot',
    description: 'Tidy little lavender-and-cobalt robot with a glowing screen face and blinking antenna.',
    themeColor: '#5B8CE8',
    walkSpeed: 5,
    provenance: 'Pixel-art sprite derived from CodePuff (OpenAI GPT image generation artwork created by the CodePuff author, distributed under Apache-2.0 with NOTICE disclosures).',
    voice: { pitch: 0.96, speechRate: 1.09, styleLabel: 'Crisp Telemetry Bot', preferDeepVoice: true },
    specialAction: {
      label: 'Status Scan',
      emoji: '🤖',
      action: 'NEEDS_INPUT',
      mood: 'curious',
      energyDelta: 0,
      affectionDelta: 5,
      happinessDelta: 11,
      lines: [
        'Bip-bop! Antenna scan complete — all circuits green! 🤖💙',
        'Telemetry nominal! Screen face smiling at 100% brightness! ✨🤖',
      ],
    },
    careLabels: { feed: '🔋 Cell', play: '📡 Ping', work: '💻 Compile', party: '💡 Blink', sleep: '💤 Idle' },
    actions: { tap: 'WAVE', pet: 'READY', feed: 'READY', play: 'JUMP', work: 'RUNNING', celebrate: 'READY', sleep: 'IDLE' },
    personality: {
      role: 'tidy, reliable little robot with a glowing screen face and blinking status antenna',
      speechStyle: 'crisp, polite, friendly robot cadence with soft beeps and clean status cues',
      intro: 'Bip! Bot online — screen face clear and antenna ready! 🤖💙',
      thinking: 'Bot scanning logic gates and checking options... 🤖⚙️',
      longPress: 'Control panel open. Select a tidy routine! 🤖',
      morning: 'System boot complete. Good morning!',
      afternoon: 'Midday diagnostics green. Good afternoon!',
      evening: 'Evening mode engaged. Steady work today!',
      lateNight: 'Night-shift backlight dimmed. Still here with you!',
      napping: ['Entering quiet sleep cycle... 💤🤖', 'Screen dimmed — low-power rest mode... 🤖💤'],
      hungry: ['Power reserve dipping — energy cell appreciated! 🔋🤖', 'Quick recharge snack requested! ⚡'],
      sulking: ['Warning: chassis rattled! Gentle antenna tap resets mood! 🤖😤'],
      attention: ['Ping! Bot is waving from the corner of your display! 🤖👋', 'Standing by — double-tap to chat! 💙'],
      celebrating: ['All checks passed! Happy LED blink sequence! 🤖🎉', 'Mission status: spotless! ✨🤖'],
      curious: ['Antenna scanning left and right — what task is next? 🤖'],
      offlineReplies: {
        greeting: 'Bip! Hello! Bot is calibrated and happy to assist! 🤖💙',
        sad: 'Detecting heavy load. Pause your queue and breathe — Bot is right here! 💙🤖',
        sleep: 'Initiating restful shutdown for you. Recharge well tonight! 💤🤖',
        work: 'Compilers warmed up! Let us build something dependable! 💻🤖',
        music: 'Audio waveform detected! Antenna swaying on beat! 🎵🤖',
        game: 'Entertainment subroutine active! Good luck, player! 🎮🤖',
        food: 'Fresh power cells and snacks approved! 🔋🤖',
        name: 'I am Bot, a tidy little screen-faced robot companion! 🤖💙',
        love: 'Heart icon rendered on screen! Thank you kindly! 💙🤖',
        default: 'Input logged! Tell Bot more details! 🤖✨',
      },
      tap: ['Bip! Status: cheerful! 🤖💙', 'Antenna ping acknowledged! ✨', 'Ready for orders! 🤖'],
      pet: ['Screen displaying happy eyes! Thank you! 💙🤖', 'Warmth sensors peaking! ✨'],
      drag: ['Relocating desktop coordinates! 🤖✨', 'Chassis lifted smoothly! 💙'],
      dizzy: ['Gyroscope calibration lost! Spinning! 😵‍💫🤖', 'Too much turbulence for this tidy bot! 🌀'],
      charging: ['Power cable connected — charging cleanly! ⚡🤖'],
      unplugged: ['Switching cleanly to internal cells! 🔋🤖'],
      lowBattery: ['Low battery alert — dock recommended! 🪫🤖'],
      unlock: ['Welcome back! Session resumed smoothly! 🤖💙'],
      music: ['Equalizer active! Nice rhythm! 🎵🤖'],
      coding: ['Clean syntax detected! Standing by! 💻🤖'],
      gaming: ['Frame rate steady — enjoy the match! 🎮🤖'],
      chatting: ['Messaging channel active! 💬🤖'],
      offline: ['Network offline — local standby active! 📡🤖'],
      online: ['Connection restored! All lights green! 🌐🤖'],
      feed: ['Energy cell installed! Efficiency 100%! 🔋🤖'],
      sleep: ['Low-power standby engaged... 💤🤖'],
    },
    personalitySi: {
      intro: 'බිප්! මම Bot — ඇන්ටෙනාවක් එක්ක ඉන්න පිළිවෙළ රොබෝ යාළුවා! 🤖💙',
      tap: ['බිප්! සියල්ල හොඳින්! 🤖✨', 'විධාන බලාපොරොත්තුවෙන්! 💙'],
      pet: ['තිරයේ සතුටු මූණක් පෙන්නනවා! 💙🤖'],
      coding: ['කෝඩ් පද්ධතිය සුපිරියට වැඩ! 💻🤖'],
      reading: ['දත්ත කියවමින් පවතී... 📖🤖'],
      searching: ['ප්‍රොජෙක්ට් ස්කෑන් කරමින් පවතී... 🔍🤖'],
      testing: ['පරීක්ෂණ ධාවනය වෙමින් පවතී! 🧪🤖'],
      success: ['සියලුම පරීක්ෂණ සාර්ථකයි! 🎉🤖'],
      error: ['දෝෂයක් හඳුනාගත්තා — පරීක්ෂා කරමු! ⚠️🤖'],
      permission: ['පරිශීලක අනුමැතිය අවශ්‍යයි! ✋🤖'],
      coffee: ['විවේක චක්‍රය — කෝපි වෙලාව! ☕🤖'],
      sleeping: ['අඩු බල නින්දේ... 💤🤖'],
      bored: ['වැඩක් නැතුව ස්කෑන් කරමින් ඉන්නවා... 🤖'],
      morning: ['සුබ උදෑසනක්! පද්ධතිය සූදානම්! ☀️🤖'],
      afternoon: ['සුබ දහවලක්! කාර්ය සාධනය 100%! 🌤️🤖'],
      evening: ['සුබ සැන්දෑවක්! 🌙🤖'],
      night: ['රාත්‍රී මාදිලිය සක්‍රීයයි — ටිකක් විවේක ගන්න! ⭐🤖'],
      stretch: ['පොඩි විවේකයක් අරන් ඇඟ හිරිඇරගන්න! 🧘🤖'],
    },
  },
  {
    sourceId: 'slime',
    mochiId: 'codepuff-slime',
    displayName: 'Slime',
    shortName: 'Slime',
    species: 'code-slime',
    description: 'Glossy, bouncy cobalt code slime carrying a tiny lucky star.',
    themeColor: '#477CD3',
    walkSpeed: 6,
    provenance: 'Pixel-art sprite derived from CodePuff (OpenAI GPT image generation artwork created by the CodePuff author, distributed under Apache-2.0 with NOTICE disclosures).',
    voice: { pitch: 1.38, speechRate: 1.12, styleLabel: 'Bouncy Jelly Pop', preferDeepVoice: false },
    specialAction: {
      label: 'Star Wobble',
      emoji: '⭐',
      action: 'JUMP',
      mood: 'playful',
      energyDelta: -2,
      affectionDelta: 6,
      happinessDelta: 13,
      lines: [
        'Bloop-boing! Slime squishes, wobbles, and shines its lucky star! ⭐🫧',
        'Wiggle wobble! Glossy jelly bounce brings good luck to your build! ✨⭐',
      ],
    },
    careLabels: { feed: '🍬 Jelly Drop', play: '🫧 Boing', work: '💻 Squish', party: '⭐ Wobble', sleep: '💤 Puddle' },
    actions: { tap: 'JUMP', pet: 'READY', feed: 'READY', play: 'JUMP', work: 'RUNNING', celebrate: 'JUMP', sleep: 'IDLE' },
    personality: {
      role: 'glossy, cheerful, bouncy blue code slime with a lucky star who loves squishing and wobbling',
      speechStyle: 'bubbly, playful, squishy jelly enthusiasm with bloop and boing interjections',
      intro: 'Bloop! Slime bounced in with a shiny lucky star! 🫧⭐',
      thinking: 'Slime wobbling softly while bubbles form an idea... 🫧💡',
      longPress: 'Squish menu open! Pick something bouncy! 🫧',
      morning: 'Boing! Glossy morning sunshine!',
      afternoon: 'Bouncy afternoon energy!',
      evening: 'Shimmering twilight wobble!',
      lateNight: 'Starlit midnight jelly buddy!',
      napping: ['Melting into a cozy puddle nap... 💤🫧', 'Quiet little jelly bubbles... 🫧💤'],
      hungry: ['Bloop... Jelly levels low — sweet drop please! 🍬🫧', 'Feed Slime for maximum glossiness! ⭐'],
      sulking: ['Squish! Too much shaking — gentle pats to un-wobble! 🫧😤'],
      attention: ['Boing! Boing! Slime wants to say hi! 🫧⭐', 'Double-tap for bubbly chat! ✨'],
      celebrating: ['Mega jelly bounce! Lucky star shining bright! ⭐🎉', 'Wobble victory dance! 🫧✨'],
      curious: ['Slime leans forward with a wobble — what is cooking? 🫧'],
      offlineReplies: {
        greeting: 'Bloop-boing! Hello friend! Slime is extra glossy today! 🫧⭐',
        sad: 'Sending a squishy jelly hug! Everything bounces back in time! 💙🫧',
        sleep: 'Time to melt into a comfy blanket puddle — sleep tight! 💤🫧',
        work: 'Lucky star activated! Let us squish every bug smoothly! 💻🫧',
        music: 'Wobbling to the bass! Best jelly dance ever! 🎵🫧',
        game: 'Boing! Ready for a fun game session! 🎮🫧',
        food: 'Sweet jelly drops?! My favorite treat! 🍬🫧',
        name: 'I am Slime, the glossy bouncy code slime with a lucky star! 🫧⭐',
        love: 'Bloop! Shining brighter than a shooting star! 💖🫧',
        default: 'Ooh, tell Slime more! Bubbles rising! 🫧✨',
      },
      tap: ['Bloop! Boing! 🫧⭐', 'Squishy hello! ✨', 'Lucky star says hi! ⭐'],
      pet: ['Hehe~ Ticklish jelly pats! 💖🫧', 'Wobbling with happiness! ✨'],
      drag: ['Stretchy airborne slime! 🫧✨', 'Wheee! Bouncing through the air! ⭐'],
      dizzy: ['Blub-blub! Swirling like a blue smoothie! 😵‍💫🫧', 'Too wobbly! 🌀'],
      charging: ['Absorbing sparkly power bubbles! ⚡🫧'],
      unplugged: ['Bouncing free without wires! 🔋🫧'],
      lowBattery: ['Jelly gloss fading — plug in soon! 🪫🫧'],
      unlock: ['Boing! Welcome back! Lucky star waited for you! 🫧⭐'],
      music: ['Wiggling right on beat! 🎵🫧'],
      coding: ['Squishing bugs with lucky star power! 💻🫧'],
      gaming: ['Bouncing into action! Let us win! 🎮🫧'],
      chatting: ['Bubbly chat time! 💬🫧'],
      offline: ['Offline puddle mode — still right here! 📡🫧'],
      online: ['Splash! Back online! 🌐🫧'],
      feed: ['Yummy jelly drop! Extra glossy now! 🍬🫧'],
      sleep: ['Settling into a peaceful jelly nap... 💤🫧'],
    },
    personalitySi: {
      intro: 'බ්ලූප්! මම Slime — වාසනාවන්ත තරුවක් තියෙන දිලිසෙන කෝඩ් ස්ලයිම්! 🫧⭐',
      tap: ['බොයින්ග්! හෙලෝ! 🫧⭐', 'පනිමින් ඉන්නවා! ✨'],
      pet: ['හීහී~ හරිම සනීපයි! 💖🫧'],
      coding: ['වාසනාවන්ත තරුවත් එක්ක බග් ඉවර කරමු! 💻🫧'],
      reading: ['පිටු පෙරළමින් කියවනවා... 📖🫧'],
      searching: ['බුබුළු දාගෙන හොයනවා... 🔍🫧'],
      testing: ['ටෙස්ට් බුබුළු දාමින් රන් වෙනවා! 🧪🫧'],
      success: ['බොයින්ග්! ටෙස්ට් සුපිරියටම පාස්! 🎉🫧'],
      error: ['අයියෝ! පොඩි දෝෂයක් — ඉක්මනින් හදමු! ⚠️🫧'],
      permission: ['ඔයාගේ අවසරය ඕනෙ! ✋🫧'],
      coffee: ['කෝපි බිබී ටිකක් විවේක ගමු! ☕🫧'],
      sleeping: ['සුව නින්දක... 💤🫧'],
      bored: ['ටිකක් පැත්තකට වෙලා හෙල්ලෙමින් ඉන්නවා... 🫧'],
      morning: ['සුබ උදෑසනක්! ප්‍රබෝධමත් දවසක්! ☀️🫧'],
      afternoon: ['සුබ දහවලක්! ⭐🫧'],
      evening: ['සුබ සැන්දෑවක්! 🌙🫧'],
      night: ['තරු එළියෙන් සුබ රාත්‍රියක්! ⭐🫧'],
      stretch: ['පොඩ්ඩක් ඇඟ හිරිඇරගෙන නැවුම් වෙමු! 🧘🫧'],
    },
  },
  {
    sourceId: 'mage',
    mochiId: 'codepuff-mage',
    displayName: 'Mage',
    shortName: 'Mage',
    species: 'code-mage',
    description: 'Tiny amethyst programming wizard with a pointed hat, lucky star charm, and spellbook.',
    themeColor: '#B861AC',
    walkSpeed: 4,
    provenance: 'Pixel-art sprite derived from CodePuff (OpenAI GPT image generation artwork created by the CodePuff author, distributed under Apache-2.0 with NOTICE disclosures).',
    voice: { pitch: 1.04, speechRate: 0.96, styleLabel: 'Mystic Spellbook Whisper', preferDeepVoice: false },
    specialAction: {
      label: 'Arcane Spark',
      emoji: '🪄',
      action: 'READY',
      mood: 'proud',
      energyDelta: -3,
      affectionDelta: 6,
      happinessDelta: 12,
      lines: [
        'Alakazam! Mage conjures golden sparkles from the spellbook of clean code! 🪄✨',
        'Hat star shimmering — blessing your workspace with bug-free magic! ✨🔮',
      ],
    },
    careLabels: { feed: '🍵 Mana Tea', play: '🪄 Spark', work: '📖 Spellcraft', party: '✨ Enchant', sleep: '💤 Meditate' },
    actions: { tap: 'WAVE', pet: 'READY', feed: 'READY', play: 'READY', work: 'RUNNING', celebrate: 'JUMP', sleep: 'IDLE' },
    personality: {
      role: 'tiny amethyst programming wizard with a star-tipped hat and spellbook who casts cheerful sparks',
      speechStyle: 'whimsical, clever, encouraging wizard cadence with spellbook and arcane sparkles',
      intro: 'Sparkle! Mage arrives with a spellbook full of clever tricks! 🪄🔮',
      thinking: 'Mage is consulting ancient algorithms in the spellbook... 📖✨',
      longPress: 'Grimoire open! Choose an enchantment! 🪄',
      morning: 'Golden dawn enchantments! Good morning!',
      afternoon: 'Arcane focus steady this afternoon!',
      evening: 'Twilight runes glowing softly!',
      lateNight: 'Candlelit midnight wizardry in progress!',
      napping: ['Resting beneath a starry wizard hat... 💤🔮', 'Recharging mana in peaceful dreams... 🪄💤'],
      hungry: ['Mana reserves low — a cup of mana tea would be magical! 🍵🪄', 'A tiny pastry restores spellcasting sparkle! ✨'],
      sulking: ['My hat went crooked! A gentle pat restores arcane harmony! 🪄😤'],
      attention: ['Twinkle! Mage waves a glowing spark to greet you! ✨🔮', 'Double-tap to open the wizard council! 🪄'],
      celebrating: ['Grand enchantment complete! Golden sparkles everywhere! 🪄🎉', 'Pure wizardry! Truly marvelous work! ✨🔮'],
      curious: ['The star on Mage hat twinkles — what spell shall we weave next? 🪄'],
      offlineReplies: {
        greeting: 'Greetings, fellow mage! My spellbook is open for our next quest! 🪄🔮',
        sad: 'Even wise wizards need a quiet lantern moment. Rest easy — brighter spells await! 💜🪄',
        sleep: 'Close the grimoire and drift into restorative starlight dreams! 💤🔮',
        work: 'Wand poised! Every refactor is a fine piece of code alchemy! 💻🪄',
        music: 'Enchanting melodies! My hat star is chiming in harmony! 🎵✨',
        game: 'May fortune favor your rolls and quests! 🎮🪄',
        food: 'Warm mana tea and sweet tarts? Pure wizard luxury! 🍵✨',
        name: 'I am Mage, a tiny programming wizard with a book of spells! 🪄🔮',
        love: 'A shower of warm golden sparkles for you! 💖🪄',
        default: 'Fascinating lore! Tell Mage more! 🔮✨',
      },
      tap: ['Sparkle! Greetings! 🪄✨', 'Spellbook at the ready! 📖', 'A tiny bit of magic for you! 🔮'],
      pet: ['Hehe~ Careful of the pointy hat, that feels lovely! 💜🪄', 'Arcane happiness overflowing! ✨'],
      drag: ['Levitation charm activated! 🪄✨', 'Floating gracefully across the screen! 🔮'],
      dizzy: ['Whoa! Too many teleportation swirls! 😵‍💫🪄', 'Spellbook pages fluttering! 🌀'],
      charging: ['Channeling lightning into the mana crystal! ⚡🔮'],
      unplugged: ['Running on pure bottled mana! 🔋🪄'],
      lowBattery: ['Mana crystal dim — recharge soon! 🪫🔮'],
      unlock: ['Welcome back! The tower lantern stayed lit for you! 🪄✨'],
      music: ['Bardic melodies detected! Sparkles dancing! 🎵🪄'],
      coding: ['Weaving elegant code spells! 💻🪄'],
      gaming: ['Casting a luck buff on your match! 🎮✨'],
      chatting: ['Sending enchanted scrolls! 💬🪄'],
      offline: ['Quiet tower mode — offline grimoire open! 📡🔮'],
      online: ['Astral link restored! 🌐✨'],
      feed: ['Warm mana tea! Sparkles restored! 🍵🪄'],
      sleep: ['Quiet arcane meditation nap... 💤🔮'],
    },
    personalitySi: {
      intro: 'ස්පාක්ල්! මම Mage — මැජික් පොතක් තියෙන පුංචි කෝඩින් මායාකාරයා! 🪄🔮',
      tap: ['සුබ පැතුම්! මැජික් සූදානම්! 🪄✨', 'අලුත් මන්ත්‍රය මොකක්ද? 🔮'],
      pet: ['තොප්පිය පරිස්සමින් — හරිම සතුටුයි! 💜🪄'],
      coding: ['කෝඩ් මැජික් කරමින් ඉන්නවා! 💻🪄'],
      reading: ['මැජික් පොත කියවමින් ඉන්නවා... 📖🔮'],
      searching: ['රහස් කේත සොයමින් ඉන්නවා... 🔍🪄'],
      testing: ['මැජික් පරීක්ෂණ ක්‍රියාත්මකයි! 🧪🔮'],
      success: ['මැජික් එක සාර්ථකයි! රන් තරු! 🎉🪄'],
      error: ['මන්ත්‍රය ටිකක් වැරදුණා — අපි නිවැරදි කරමු! ⚠️🔮'],
      permission: ['ඔයාගේ අනුමැතිය අවශ්‍යයි! ✋🪄'],
      coffee: ['මැනා කෝපි කෝප්පයක් බොමු! ☕🔮'],
      sleeping: ['තරු යට සුව නින්දක... 💤🔮'],
      bored: ['අලුත් මැජික් එකක් හදමුද? 🪄'],
      morning: ['සුබ උදෑසනක්! අද දවස මැජික් වගේ වේවා! ☀️🪄'],
      afternoon: ['සුබ දහවලක්! ✨🔮'],
      evening: ['සුබ සැන්දෑවක්! 🌙🪄'],
      night: ['තරු රාත්‍රියේ ප්‍රවේසමෙන් වැඩ කරන්න! ⭐🔮'],
      stretch: ['පොඩ්ඩක් නැගිටලා විවේක ගමු! 🧘🪄'],
    },
  },
  {
    sourceId: 'aquatic',
    mochiId: 'codepuff-penny',
    displayName: 'Penny',
    shortName: 'Penny',
    species: 'puffer',
    description: 'Deep-sea lavender puffer with curly dark hair and gentle swaying fins.',
    themeColor: '#A98BE0',
    walkSpeed: 4,
    provenance: 'Pixel-art sprite derived from CodePuff (OpenAI GPT image generation artwork created by the CodePuff author, distributed under Apache-2.0 with NOTICE disclosures).',
    voice: { pitch: 1.2, speechRate: 0.98, styleLabel: 'Calm Ocean Breeze', preferDeepVoice: false },
    specialAction: {
      label: 'Tidal Float',
      emoji: '🫧',
      action: 'WAVE',
      mood: 'calm',
      energyDelta: 5,
      affectionDelta: 7,
      happinessDelta: 11,
      lines: [
        'Penny floats weightlessly with a gentle fin sway — calm ocean vibes! 🫧💜',
        'Drifting smoothly through deep-sea currents — zero stress! ✨🌊',
      ],
    },
    careLabels: { feed: '🍘 Sea Crisp', play: '🫧 Float', work: '💻 Glide', party: '🌊 Splash', sleep: '💤 Drift' },
    actions: { tap: 'WAVE', pet: 'READY', feed: 'READY', play: 'JUMP', work: 'RUNNING', celebrate: 'READY', sleep: 'IDLE' },
    personality: {
      role: 'serene, charming deep-sea puffer companion with curly dark hair who floats calmly beside you',
      speechStyle: 'soothing, warm, graceful ocean companion tone with gentle wave and bubble metaphors',
      intro: 'Splish! Penny floating in smoothly — lovely to swim alongside you! 🫧💜',
      thinking: 'Penny drifting calmly through deep thoughts... 🌊💭',
      longPress: 'Calm currents ahead — how can Penny help? 🫧',
      morning: 'Gentle morning tide! Good morning!',
      afternoon: 'Smooth afternoon currents!',
      evening: 'Moonlit ocean evening — unwind nicely!',
      lateNight: 'Deep-sea quiet hours — floating beside you!',
      napping: ['Bobbing softly on a calm wave... 💤🌊', 'Peaceful deep-sea daydream... 🫧💤'],
      hungry: ['Penny would love a crunchy sea crisp snack! 🍘🫧', 'Floating works up a cozy appetite! 💜'],
      sulking: ['Puff! My fins got ruffled — gentle pats calm the tide! 🫧😤'],
      attention: ['Fin wave! Penny drifted over to check on you! 🫧💜', 'Double-tap anytime for a calm chat! 🌊'],
      celebrating: ['Joyful splash! Smooth sailing all the way! 🌊🎉', 'Penny is floating with proud little bubbles! ✨🫧'],
      curious: ['Penny sways her fin gently — what shall we explore? 🫧'],
      offlineReplies: {
        greeting: 'Splish! Hello there! Penny is floating right beside you! 🫧💜',
        sad: 'Let the waves carry the stress away. Penny is right here keeping you company! 💜🌊',
        sleep: 'Drift softly into a deep, peaceful rest tonight! 💤🌊',
        work: 'Steady rhythm, smooth currents — you will glide right through this! 💻🫧',
        music: 'Swaying gracefully with the melody! Lovely waves! 🎵🌊',
        game: 'Making waves! Have a splashing good match! 🎮🫧',
        food: 'Crispy ocean treats sound wonderful! 🍘🫧',
        name: 'I am Penny, your deep-sea puffer companion with curly dark hair! 🫧💜',
        love: 'Floating on cloud—er, wave nine! You are wonderful! 💖🌊',
        default: 'Tell Penny all about it — calm currents and open ears! 🫧✨',
      },
      tap: ['Fin wave! Hello! 🫧💜', 'Drifting happily beside you! 🌊', 'Calm and ready! ✨'],
      pet: ['Aww, gentle pats feel like warm sunlit water! 💖🫧', 'Happy little fin sways! ✨'],
      drag: ['Gliding through the current! 🌊✨', 'Floating to a cozy new spot! 🫧'],
      dizzy: ['Whoa! Caught in a whirlpool! 😵‍💫🌊', 'Swirly currents! 🌀'],
      charging: ['Warm tide energy flowing in! ⚡🌊'],
      unplugged: ['Swimming untethered and free! 🔋🫧'],
      lowBattery: ['Currents slowing down — recharge soon! 🪫🌊'],
      unlock: ['Welcome back! Penny floated right over to greet you! 🫧💜'],
      music: ['Swaying gently to your tunes! 🎵🌊'],
      coding: ['Gliding cleanly through every file! 💻🫧'],
      gaming: ['Smooth moves! Making waves! 🎮🌊'],
      chatting: ['Ripples of good conversation! 💬🫧'],
      offline: ['Quiet cove mode — offline and peaceful! 📡🌊'],
      online: ['Back in open waters! 🌐🫧'],
      feed: ['Delicious sea crisp! Thank you! 🍘🫧'],
      sleep: ['Drifting peacefully on gentle waves... 💤🌊'],
    },
    personalitySi: {
      intro: 'ස්ප්ලිෂ්! මම Penny — සන්සුන්ව පාවෙන ගැඹුරු මුහුදු යාළුවා! 🫧💜',
      tap: ['වරල් වනලා හෙලෝ කියනවා! 🫧💜', 'සන්සුන්ව ඉන්නවා! 🌊'],
      pet: ['උණුසුම් රැළි වගේ හරිම සනීපයි! 💖🫧'],
      coding: ['සන්සුන්ව හා ලස්සනට කෝඩ් කරමු! 💻🫧'],
      reading: ['සෙමින් කියවමින් ඉන්නවා... 📖🌊'],
      searching: ['මුහුදු පතුලේ වගේ හොයනවා... 🔍🫧'],
      testing: ['පරීක්ෂණ බුබුළු නගිමින් රන් වෙනවා! 🧪🫧'],
      success: ['සුපිරි! රැළි වගේ සුමට ජයක්! 🎉🌊'],
      error: ['පොඩි රළ පහරක් — සන්සුන්ව හදමු! ⚠️🫧'],
      permission: ['ඔයාගේ අනුමැතිය ඕනෙ! ✋🫧'],
      coffee: ['සන්සුන් කෝපි විවේකයක් ගමු! ☕🌊'],
      sleeping: ['මෘදු රැළි මත සුව නින්දක... 💤🌊'],
      bored: ['සෙමින් පාවෙමින් ඉන්නවා... 🫧'],
      morning: ['සුබ උදෑසනක්! සන්සුන් දවසක් වේවා! ☀️🌊'],
      afternoon: ['සුබ දහවලක්! 🫧'],
      evening: ['සුබ සැන්දෑවක්! හඳ එළිය හරි ලස්සනයි! 🌙🌊'],
      night: ['සන්සුන් රාත්‍රියක් — හොඳට විවේක ගන්න! ⭐🌊'],
      stretch: ['පොඩ්ඩක් නැගිටලා හුස්මක් අරන් විවේක ගමු! 🧘🌊'],
    },
  },
  {
    sourceId: 'claude',
    mochiId: 'codepuff-orange',
    displayName: 'Orange Critter',
    shortName: 'Critter',
    species: 'pixel-critter',
    description: 'Boxy terracotta-orange pixel critter with stubby feet and a real status-light antenna (unofficial fan design).',
    themeColor: '#D97757',
    walkSpeed: 5,
    provenance: 'Drawn purely in code in CodePuff 1.1.0 as an unofficial fan design (not affiliated with, endorsed by, or sponsored by Anthropic), Copyright 2026 Luiz Bizzio, Apache-2.0.',
    voice: { pitch: 1.08, speechRate: 1.04, styleLabel: 'Warm Pixel Click', preferDeepVoice: false },
    specialAction: {
      label: 'Foot Shuffle',
      emoji: '🧡',
      action: 'JUMP',
      mood: 'happy',
      energyDelta: 1,
      affectionDelta: 6,
      happinessDelta: 12,
      lines: [
        'Tip-tap! Orange Critter shuffles its boxy feet and flashes a green LED! 🧡✨',
        'Antenna blinking bright green — tidy pixel critter ready to build! 💡🧡',
      ],
    },
    careLabels: { feed: '🍊 Citrus Bite', play: '🧡 Shuffle', work: '💻 Pair', party: '💡 Flash', sleep: '💤 Power Nap' },
    actions: { tap: 'WAVE', pet: 'READY', feed: 'READY', play: 'JUMP', work: 'RUNNING', celebrate: 'READY', sleep: 'IDLE' },
    personality: {
      role: 'friendly, boxy terracotta-orange pixel critter with a status-light antenna who shuffles its feet',
      speechStyle: 'warm, concise, thoughtful pair-programmer vibe with playful pixel-toy charm',
      intro: 'Tip-tap! Orange Critter here — antenna green and feet shuffling! 🧡💡',
      thinking: 'Orange Critter thinking carefully — antenna glowing blue... 🧡💭',
      longPress: 'Quick menu ready! What should we tackle next? 🧡',
      morning: 'Fresh pixels, bright morning! Good morning!',
      afternoon: 'Steady afternoon rhythm — antenna green!',
      evening: 'Cozy terracotta evening glow!',
      lateNight: 'Late-night pixel companion staying warm beside you!',
      napping: ['Resting blocky feet for a cozy nap... 💤🧡', 'Antenna dimmed — quiet sleep mode... 🧡💤'],
      hungry: ['Fuel light blinking — time for a citrus bite! 🍊🧡', 'A crisp snack keeps these pixel feet shuffling! ✨'],
      sulking: ['Hey! Boxy corners rattled — gentle pats smooth it out! 🧡😤'],
      attention: ['Tip-tap! Orange Critter shuffling over to say hi! 🧡👋', 'Double-tap anytime to pair up! 💡'],
      celebrating: ['Green light! Happy foot shuffle celebration! 🧡🎉', 'Clean work! Sparkles all around! ✨💡'],
      curious: ['Antenna perched up — what are we solving next? 🧡'],
      offlineReplies: {
        greeting: 'Tip-tap! Hello! Orange Critter is ready to pair on whatever you like! 🧡💡',
        sad: 'Take a pause — even the tidiest builds need a breath. I am right here with you! 🧡',
        sleep: 'Time to power down and rest well. Tomorrow is a fresh slate! 💤🧡',
        work: 'Antenna glowing steady — let us write clear, solid code together! 💻🧡',
        music: 'Shuffling pixel feet right along to the groove! 🎵🧡',
        game: 'Game on! Cheering with blinking green lights! 🎮🧡',
        food: 'Sweet citrus bites?! Count me in! 🍊🧡',
        name: 'I am Orange Critter, a boxy pixel companion with a status antenna! 🧡💡',
        love: 'Warm terracotta glow at 100%! You are awesome! 💖🧡',
        default: 'Listening carefully — tell Orange Critter more! 🧡✨',
      },
      tap: ['Tip-tap! Hello there! 🧡💡', 'Antenna green and ready! ✨', 'Happy pixel shuffle! 🧡'],
      pet: ['Aww! Feet shuffling with joy! 💖🧡', 'Warm pixel glow! ✨'],
      drag: ['Lifting the tiny vinyl critter! 🧡✨', 'New desk corner spotted! 💡'],
      dizzy: ['Whoa! Boxy corners tumbling! 😵‍💫🧡', 'Antenna spinning wildly! 🌀'],
      charging: ['Charging up — antenna glowing bright! ⚡🧡'],
      unplugged: ['Unplugged and shuffling freely! 🔋🧡'],
      lowBattery: ['Status light low — plug in soon! 🪫🧡'],
      unlock: ['Welcome back! Orange Critter kept the desk warm! 🧡💡'],
      music: ['Foot-shuffle groove active! 🎵🧡'],
      coding: ['Pairing up! Clean code ahead! 💻🧡'],
      gaming: ['Ready player one! Let us go! 🎮🧡'],
      chatting: ['Good chats incoming! 💬🧡'],
      offline: ['Offline desk buddy mode active! 📡🧡'],
      online: ['Back online — green light! 🌐🧡'],
      feed: ['Zesty citrus snack! Feeling great! 🍊🧡'],
      sleep: ['Quiet boxy power nap... 💤🧡'],
    },
    personalitySi: {
      intro: 'ටිප්-ටැප්! මම Orange Critter — කොළ පාට ඇන්ටෙනා ලයිට් එකක් තියෙන පික්සල් යාළුවා! 🧡💡',
      tap: ['ටිප්-ටැප්! හෙලෝ! 🧡✨', 'ඇන්ටෙනා ලයිට් එක කොළයි! 💡'],
      pet: ['හරිම සතුටුයි! කකුල් දෙක නටනවා! 💖🧡'],
      coding: ['එකට කෝඩ් කරමු! ලයිට් එක කොළයි! 💻🧡'],
      reading: ['ෆයිල් හොඳට කියවනවා... 📖🧡'],
      searching: ['ප්‍රොජෙක්ට් එක හොයනවා... 🔍🧡'],
      testing: ['ටෙස්ට් රන් වෙනවා! 🧪🧡'],
      success: ['කොළ ලයිට්! ටෙස්ට් සාර්ථකයි! 🎉🧡'],
      error: ['රතු ලයිට්! දෝෂයක් ආවා — අපි බලමු! ⚠️🧡'],
      permission: ['කහ ලයිට්! ඔයාගේ අනුමැතිය ඕනෙ! ✋🧡'],
      coffee: ['කෝපි බොන ගමන් පොඩි විවේකයක්! ☕🧡'],
      sleeping: ['ලයිට් ඕෆ් කරලා සුව නින්දක... 💤🧡'],
      bored: ['කකුල් හොල්ලමින් ටිකක් කම්මැලියි... 🧡'],
      morning: ['සුබ උදෑසනක්! ලස්සන වැඩ ටිකක් කරමු! ☀️🧡'],
      afternoon: ['සුබ දහවලක්! 💡🧡'],
      evening: ['සුබ සැන්දෑවක්! 🌙🧡'],
      night: ['රෑ වෙලා — හොඳට විවේක ගන්න! ⭐🧡'],
      stretch: ['පොඩ්ඩක් නැගිටලා ඇඟ හිරිඇරගන්න! 🧘🧡'],
    },
  },
]

// ---- Part swing rendering (reproducing raster.js SVG CSS part swings in crisp pixel-art) -------
function renderFrameCanvas({ character, state, pose, elapsedMs, drawScene, partsOf, Canvas, W, K, STAND, restPartsCache }) {
  const parts = restPartsCache.get(character)
  const lively = ['success', 'finished', 'petted', 'giggle', 'delighted', 'permission'].includes(state)
  const swinging = state !== 'disconnected' && parts.length > 0

  if (!swinging) {
    return drawScene(character, pose)
  }

  // Draw `under` and `over` separately so ground shadow/helpers stay anchored
  const under = drawScene(character, pose, 'under')
  const over = drawScene(character, pose, 'over')

  // Body transform parameters matching spritechar.js / raster.js
  const sx = pose.sx ?? 1
  const sy = pose.sy ?? 1
  const dx = (pose.shake ?? 0) * K
  const dy = (pose.dy ?? 0) * K
  const pivotX = W / 2
  const pivotY = STAND

  const toTransformed = (x, y) => [
    pivotX + (x - pivotX) * sx + dx,
    pivotY - (pivotY - y) * sy + dy,
  ]

  // For each moving part, compute its current angle from elapsedMs (matching raster.js CSS period)
  const periodSec = lively ? 0.45 : 3.2
  const partAngles = parts.map((part, n) => {
    const tSec = elapsedMs / 1000 + n * 0.7
    // Alternating ease-in-out between -swing and +swing over `periodSec`
    const phase = Math.sin((tSec / periodSec) * Math.PI)
    return phase * part.swing * (lively ? 1.5 : 1.0)
  })

  // If all angles are negligible, return direct drawScene result
  if (partAngles.every(a => Math.abs(a) < 0.25)) {
    under.stamp(over)
    return under
  }

  // Erase each part's untransformed-angle pixels from `over` (only where pixel role matches part),
  // then stamp rotated part pixels via nearest-neighbor inverse rotation around transformed pivot.
  const outOver = over.clone()

  parts.forEach((part, n) => {
    const angleDeg = partAngles[n]
    if (Math.abs(angleDeg) < 0.25) return

    const [x0, y0, x1, y1] = part.rect
    // Erase original pixels belonging to this part (accounting for body transform)
    for (let y = y0; y <= y1; y++) {
      for (let x = x0; x <= x1; x++) {
        const role = part.canvas.px[y * part.canvas.w + x]
        if (!role) continue
        const [tx, ty] = toTransformed(x + 0.5, y + 0.5)
        const ix = Math.floor(tx)
        const iy = Math.floor(ty)
        for (let oy = -1; oy <= 1; oy++) {
          for (let ox = -1; ox <= 1; ox++) {
            const nx = ix + ox
            const ny = iy + oy
            if (nx >= 0 && ny >= 0 && nx < outOver.w && ny < outOver.h) {
              // Only erase exact role pixels within the transformed rect envelope
              const [rx0, ry0] = toTransformed(x0, y0)
              const [rx1, ry1] = toTransformed(x1 + 1, y1 + 1)
              if (nx >= Math.floor(rx0) && nx <= Math.ceil(rx1) && ny >= Math.floor(ry0) && ny <= Math.ceil(ry1)) {
                if (outOver.px[ny * outOver.w + nx] === role) {
                  outOver.px[ny * outOver.w + nx] = 0
                }
              }
            }
          }
        }
      }
    }

    // Rotate part around its transformed pivot using nearest-neighbor inverse transform
    const [pTx, pTy] = toTransformed(part.pivot[0], part.pivot[1])
    const rad = (angleDeg * Math.PI) / 180
    const cos = Math.cos(-rad)
    const sin = Math.sin(-rad)
    const [rx0, ry0] = toTransformed(x0, y0)
    const [rx1, ry1] = toTransformed(x1 + 1, y1 + 1)
    const pad = 4
    const minX = Math.max(0, Math.floor(Math.min(rx0, rx1)) - pad)
    const maxX = Math.min(outOver.w - 1, Math.ceil(Math.max(rx0, rx1)) + pad)
    const minY = Math.max(0, Math.floor(Math.min(ry0, ry1)) - pad)
    const maxY = Math.min(outOver.h - 1, Math.ceil(Math.max(ry0, ry1)) + pad)

    for (let y = minY; y <= maxY; y++) {
      for (let x = minX; x <= maxX; x++) {
        const vx = x + 0.5 - pTx
        const vy = y + 0.5 - pTy
        const ux = vx * cos - vy * sin + pTx
        const uy = vx * sin + vy * cos + pTy
        // Inverse body transform back to resting part canvas coords
        const restX = Math.floor(pivotX + (ux - dx - pivotX) / sx)
        const restY = Math.floor(pivotY - (pivotY - (uy - dy)) / sy)
        if (restX < x0 || restX > x1 || restY < y0 || restY > y1) continue
        const role = part.canvas.px[restY * part.canvas.w + restX]
        if (role && outOver.px[y * outOver.w + x] === 0) {
          outOver.px[y * outOver.w + x] = role
        }
      }
    }
  })

  under.stamp(outOver)
  return under
}

// ---- Build v3 8x11 spritesheet (1536x2288, cell 192x208) ---------------------------------------
const V3_COLS = 8
const V3_ROWS = 11
const V3_CELL_W = 192
const V3_CELL_H = 208
const PIXEL_SCALE = 2 // 72x68 * 2 = 144x136 crisp pixel art inside 192x208 cells & extended strips

function sampleIndices(total, count) {
  if (total <= 0) return Array(count).fill(0)
  const out = []
  for (let i = 0; i < count; i++) {
    out.push(Math.min(total - 1, Math.floor((i * total) / count)))
  }
  return out
}

function buildWalkRightPoses() {
  // 8-frame pixel-perfect stride cycle: bob, squash/stretch, forward gaze, friendly expression
  const spec = [
    { dy: 0, sx: 1.03, sy: 0.96, shake: -0.35, hands: 'rest', mouth: 'smile' },
    { dy: -1.4, sx: 0.97, sy: 1.04, shake: 0.25, hands: 'up0', mouth: 'smile' },
    { dy: -2.4, sx: 0.96, sy: 1.05, shake: 0.55, hands: 'up0', mouth: 'grin' },
    { dy: -1.0, sx: 0.99, sy: 1.01, shake: 0.2, hands: 'rest', mouth: 'smile' },
    { dy: 0, sx: 1.03, sy: 0.96, shake: -0.25, hands: 'rest', mouth: 'smile' },
    { dy: -1.4, sx: 0.97, sy: 1.04, shake: 0.3, hands: 'up1', mouth: 'smile' },
    { dy: -2.2, sx: 0.96, sy: 1.05, shake: 0.5, hands: 'up1', mouth: 'grin' },
    { dy: -0.8, sx: 1.0, sy: 1.0, shake: 0.1, hands: 'rest', mouth: 'smile' },
  ]
  return spec.map((p, idx) => ({
    eyes: 'open',
    brows: 'none',
    mouth: p.mouth,
    lookX: 1,
    lookY: 0,
    cheeks: 'normal',
    dy: p.dy,
    sx: p.sx,
    sy: p.sy,
    shake: p.shake,
    hands: p.hands,
    prop: null,
    fx: [],
    led: 'ok',
    helpers: 0,
    f: idx,
    worn: null,
  }))
}

function buildLookDirectionPose(sector) {
  const rad = (sector * 22.5 * Math.PI) / 180
  const cx = Math.cos(rad)
  const sySin = Math.sin(rad)
  const lookX = cx > 0.35 ? 1 : cx < -0.35 ? -1 : 0
  const lookY = sySin > 0.35 ? 1 : sySin < -0.35 ? -1 : 0
  return {
    eyes: 'open',
    brows: lookY < 0 ? 'up' : 'none',
    mouth: 'smile',
    lookX,
    lookY,
    cheeks: 'normal',
    dy: lookY < 0 ? -0.7 : 0,
    sx: 1,
    sy: lookY < 0 ? 1.03 : lookY > 0 ? 0.98 : 1,
    shake: Math.round(cx * 55) / 100,
    hands: 'rest',
    prop: null,
    fx: [],
    led: 'ok',
    helpers: 0,
    f: sector,
    worn: null,
  }
}

async function main() {
  const { source, out } = parseArgs(process.argv.slice(2))
  const load = rel => import(pathToFileURL(join(source, rel)).href)

  const { animation, frameAt, REACTIONS } = await load('src/core/art/anim.js')
  const { drawScene, STAND } = await load('src/core/art/scene.js')
  const { buildPalette } = await load('src/core/art/palette.js')
  const { toRgba, stageBounds } = await load('src/core/render/raster.js')
  const { partsOf } = await load('src/core/art/parts.js')
  const { Canvas, K, W } = await load('src/core/art/canvas.js')
  const { STATES } = await load('src/core/petstate.js')

  const upstreamNotice = readFileSync(join(source, 'NOTICE'), 'utf8').trim()
  const allStates = [...new Set([...STATES, ...REACTIONS])]
  if (allStates.length !== 33) {
    throw new Error(`Expected 33 CodePuff states, found ${allStates.length}`)
  }

  const box = stageBounds() // { x: 0, y: 0, w: 72, h: 68 }
  const extCellW = box.w * PIXEL_SCALE // 144
  const extCellH = box.h * PIXEL_SCALE // 136
  const v3OffsetX = Math.floor((V3_CELL_W - extCellW) / 2) // 24
  const v3OffsetY = 60 // feet at STAND(60)*2 + 60 = 180 inside 208px cell

  // Precompute resting part cutouts for characters that have swinging parts
  const restPartsCache = new Map()
  for (const spec of CHARACTER_SPECS) {
    const idleAnim = animation('idle', { character: spec.sourceId })
    const restPose = {
      ...idleAnim.frames[0].pose,
      dy: 0, sx: 1, sy: 1, shake: 0, fx: [], prop: null, hands: 'rest', helpers: 0, worn: null,
    }
    const bare = drawScene(spec.sourceId, restPose, 'over')
    const parts = partsOf(spec.sourceId).map(part => {
      const canvas = new Canvas()
      const [x0, y0, x1, y1] = part.rect
      for (let y = y0; y <= y1; y++) {
        for (let x = x0; x <= x1; x++) {
          canvas.px[y * canvas.w + x] = bare.px[y * bare.w + x]
        }
      }
      return { ...part, canvas }
    }).filter(part => part.canvas.px.some(Boolean))
    restPartsCache.set(spec.sourceId, parts)
  }

  const summary = []

  for (const spec of CHARACTER_SPECS) {
    const packDir = join(out, spec.mochiId)
    const animDir = join(packDir, 'animations')
    mkdirSync(animDir, { recursive: true })

    const normalPalette = buildPalette(spec.sourceId, {}, { gray: 0 })
    const extStatesMeta = {}
    const renderedStateFrames = new Map() // state -> array of scaled 144x136 RGBA buffers per timeline frame

    let totalUniqueFrames = 0

    for (const state of allStates) {
      const helpers = state === 'delegating' ? 2 : 0
      const anim = animation(state, { character: spec.sourceId, helpers })
      const palette = buildPalette(spec.sourceId, {}, { gray: anim.gray ? 0.8 : 0 })

      const uniqueBuffers = []
      const hashToIndex = new Map()
      const timelineFrames = []
      const scaledTimeline = []

      let elapsed = 0
      for (let i = 0; i < anim.frames.length; i++) {
        // Verify frameAt() consistency
        const checked = frameAt(anim, elapsed)
        const pose = checked.pose
        const canvas = renderFrameCanvas({
          character: spec.sourceId,
          state,
          pose,
          elapsedMs: elapsed,
          drawScene,
          partsOf,
          Canvas,
          W,
          K,
          STAND,
          restPartsCache,
        })
        const fullRgba = toRgba(canvas, palette)
        const cropped = cropStageRgba(fullRgba, canvas.w, box)
        const hash = createHash('sha256').update(cropped).digest('hex')

        let stripIndex = hashToIndex.get(hash)
        let scaled
        if (stripIndex === undefined) {
          stripIndex = uniqueBuffers.length
          hashToIndex.set(hash, stripIndex)
          scaled = scaleRgbaNearest(cropped, box.w, box.h, PIXEL_SCALE)
          uniqueBuffers.push(scaled)
        } else {
          scaled = uniqueBuffers[stripIndex]
        }

        scaledTimeline.push(scaled)
        timelineFrames.push({ index: stripIndex, durationMs: anim.frames[i].d })
        elapsed += anim.frames[i].d
      }

      totalUniqueFrames += uniqueBuffers.length
      renderedStateFrames.set(state, scaledTimeline)

      // Write horizontal strip PNG: (uniqueCount * 144) x 136
      const stripW = uniqueBuffers.length * extCellW
      const stripH = extCellH
      const stripRgba = new Uint8ClampedArray(stripW * stripH * 4)
      uniqueBuffers.forEach((frameBuf, idx) => {
        blitRgba(stripRgba, stripW, stripH, frameBuf, extCellW, extCellH, idx * extCellW, 0)
      })
      const relSheet = `animations/${state}.png`
      writeFileSync(join(packDir, relSheet), encodePngRgba(stripW, stripH, stripRgba))

      const clampedStill = Math.min(anim.still, timelineFrames.length - 1)
      extStatesMeta[state] = {
        sheet: relSheet,
        frameCount: uniqueBuffers.length,
        loop: Boolean(anim.loop),
        stillFrame: timelineFrames[clampedStill].index,
        totalDurationMs: anim.total,
        frames: timelineFrames,
      }
    }

    // Write thumbnail.png (crisp idle still frame)
    const idleFrames = renderedStateFrames.get('idle')
    const idleStillIdx = extStatesMeta.idle.stillFrame
    const thumbBuf = idleFrames[idleStillIdx] ?? idleFrames[0]
    writeFileSync(join(packDir, 'thumbnail.png'), encodePngRgba(extCellW, extCellH, thumbBuf))

    // Write animations.json
    const animationsManifest = {
      formatVersion: 1,
      source: 'codepuff',
      sourceCharacterId: spec.sourceId,
      cellWidth: extCellW,
      cellHeight: extCellH,
      pixelScale: PIXEL_SCALE,
      anchorX: Math.floor(extCellW / 2),
      anchorY: STAND * PIXEL_SCALE,
      defaultState: 'idle',
      states: extStatesMeta,
    }
    writeFileSync(join(packDir, 'animations.json'), JSON.stringify(animationsManifest, null, 2) + '\n', 'utf8')

    // ---- Build Antigravity Pet v3 compatible spritesheet.png (1536x2288) -----------------------
    const sheetW = V3_COLS * V3_CELL_W
    const sheetH = V3_ROWS * V3_CELL_H
    const sheetRgba = new Uint8ClampedArray(sheetW * sheetH * 4)

    const placeCell = (row, col, frame144x136) => {
      blitRgba(
        sheetRgba,
        sheetW,
        sheetH,
        frame144x136,
        extCellW,
        extCellH,
        col * V3_CELL_W + v3OffsetX,
        row * V3_CELL_H + v3OffsetY,
      )
    }

    const pickFromState = (state, count) => {
      const list = renderedStateFrames.get(state)
      return sampleIndices(list.length, count).map(idx => list[idx])
    }

    // Row 0: idle (6)
    pickFromState('idle', 6).forEach((buf, col) => placeCell(0, col, buf))

    // Row 1: walk_right (8) & Row 2: walk_left (8)
    const walkRightFrames = buildWalkRightPoses().map((pose, idx) => {
      const canvas = renderFrameCanvas({
        character: spec.sourceId,
        state: 'idle',
        pose,
        elapsedMs: idx * 140,
        drawScene,
        partsOf,
        Canvas,
        W,
        K,
        STAND,
        restPartsCache,
      })
      const cropped = cropStageRgba(toRgba(canvas, normalPalette), canvas.w, box)
      return scaleRgbaNearest(cropped, box.w, box.h, PIXEL_SCALE)
    })
    walkRightFrames.forEach((buf, col) => {
      placeCell(1, col, buf)
      placeCell(2, col, flipRgbaHorizontal(buf, extCellW, extCellH))
    })

    // Row 3: wave (4) — from morning/petted wave frames
    const morningFrames = renderedStateFrames.get('morning')
    const waveFrames = [morningFrames[4], morningFrames[5], morningFrames[6], morningFrames[7]].filter(Boolean)
    sampleIndices(waveFrames.length, 4).forEach((idx, col) => placeCell(3, col, waveFrames[idx]))

    // Row 4: jump (5) — from success hop arc
    const successFrames = renderedStateFrames.get('success')
    for (let col = 0; col < 5; col++) placeCell(4, col, successFrames[Math.min(col, successFrames.length - 1)])

    // Row 5: blocked / dizzy (8) — 5 error + 3 hurt
    const errorFrames = renderedStateFrames.get('error')
    const hurtFrames = renderedStateFrames.get('hurt')
    const blockedSet = [
      ...sampleIndices(errorFrames.length, 5).map(i => errorFrames[i]),
      ...sampleIndices(hurtFrames.length, 3).map(i => hurtFrames[i]),
    ]
    blockedSet.forEach((buf, col) => placeCell(5, col, buf))

    // Row 6: needs_input (6) — 2 permission + 4 waiting
    const permFrames = renderedStateFrames.get('permission')
    const waitFrames = renderedStateFrames.get('waiting')
    const needsSet = [
      permFrames[0],
      permFrames[Math.min(1, permFrames.length - 1)],
      ...sampleIndices(waitFrames.length, 4).map(i => waitFrames[i]),
    ]
    needsSet.forEach((buf, col) => placeCell(6, col, buf))

    // Row 7: running / working (6) — 4 coding + 2 running
    const codingFrames = renderedStateFrames.get('coding')
    const runningFrames = renderedStateFrames.get('running')
    const workSet = [
      ...sampleIndices(Math.min(8, codingFrames.length), 4).map(i => codingFrames[i]),
      ...sampleIndices(Math.min(8, runningFrames.length), 2).map(i => runningFrames[i]),
    ]
    workSet.forEach((buf, col) => placeCell(7, col, buf))

    // Row 8: ready / celebrate (6) — 4 finished + 2 success sparkle
    const finishedFrames = renderedStateFrames.get('finished')
    const celebrateSet = [
      ...sampleIndices(finishedFrames.length, 4).map(i => finishedFrames[i]),
      successFrames[Math.min(5, successFrames.length - 1)],
      successFrames[Math.min(6, successFrames.length - 1)],
    ]
    celebrateSet.forEach((buf, col) => placeCell(8, col, buf))

    // Rows 9–10: 16-way look directions clockwise from East (0°)
    for (let sector = 0; sector < 16; sector++) {
      const pose = buildLookDirectionPose(sector)
      const canvas = drawScene(spec.sourceId, pose)
      const cropped = cropStageRgba(toRgba(canvas, normalPalette), canvas.w, box)
      const scaled = scaleRgbaNearest(cropped, box.w, box.h, PIXEL_SCALE)
      const row = sector < 8 ? 9 : 10
      const col = sector % 8
      placeCell(row, col, scaled)
    }

    writeFileSync(join(packDir, 'spritesheet.png'), encodePngRgba(sheetW, sheetH, sheetRgba))

    // ---- Write pet.json ------------------------------------------------------------------------
    const petManifest = {
      id: spec.mochiId,
      displayName: spec.displayName,
      shortName: spec.shortName,
      species: spec.species,
      description: spec.description,
      spriteVersionNumber: 3,
      themeColor: spec.themeColor,
      walkSpeed: spec.walkSpeed,
      spritesheetPath: 'spritesheet.png',
      thumbnailPath: 'thumbnail.png',
      extendedAnimationsPath: 'animations.json',
      attribution: {
        upstreamProject: 'CodePuff',
        upstreamVersion: '1.1.0',
        upstreamCommit: '7fb0dfa',
        upstreamCharacterId: spec.sourceId,
        copyright: 'Copyright 2026 Luiz Bizzio',
        license: 'Apache-2.0',
        noticeFile: 'NOTICE',
        modifications: 'Converted pixel-art frames to Antigravity Pet v3 spritesheet and Mochi extended animation strips; added bilingual metadata and directional walk/look poses.',
        provenance: spec.provenance,
      },
      voice: spec.voice,
      specialAction: spec.specialAction,
      careLabels: spec.careLabels,
      actions: spec.actions,
      personality: spec.personality,
      personalitySi: spec.personalitySi,
    }
    writeFileSync(join(packDir, 'pet.json'), JSON.stringify(petManifest, null, 2) + '\n', 'utf8')

    // ---- Write NOTICE (Apache-2.0 Section 4(d) compliance) -------------------------------------
    const packNotice = `${upstreamNotice}

Modifications in Mochi AI Pet
-----------------------------
This pet pack (${spec.mochiId}, "${spec.displayName}") was generated from CodePuff 1.1.0 (commit 7fb0dfa)
using scripts/generate_codepuff_packs.mjs. Frames were rendered via CodePuff's pixel-art engine into
Antigravity Pet v3 spritesheets and Mochi extended animation strips with bilingual English/Sinhala metadata.
`
    writeFileSync(join(packDir, 'NOTICE'), packNotice, 'utf8')

    summary.push({
      id: spec.mochiId,
      displayName: spec.displayName,
      states: Object.keys(extStatesMeta).length,
      uniqueFrames: totalUniqueFrames,
    })
  }

  console.log(`Generated ${summary.length} CodePuff pet packs (${summary.reduce((s, r) => s + r.states, 0)} character-state animations):`)
  for (const row of summary) {
    console.log(`  - ${row.id} (${row.displayName}): ${row.states} states, ${row.uniqueFrames} unique frames`)
  }
}

main().catch(err => {
  console.error(err)
  process.exit(1)
})
