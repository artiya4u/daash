// The website, https://artiya4u.github.io/daash/: one page in English and one in Thai. `node site/build.mjs` writes site/dist;
// GitHub does it on each push (.github/workflows/site.yml). Pictures of the dashboards and the fonts are the project's own.
import { cpSync, mkdirSync, rmSync, writeFileSync } from 'node:fs'
import { dirname, join } from 'node:path'
import { fileURLToPath } from 'node:url'

const here = dirname(fileURLToPath(import.meta.url)), root = join(here, '..'), out = join(here, 'dist')
const repo = 'https://github.com/artiya4u/daash', latest = repo + '/releases/latest', url = 'https://artiya4u.github.io/daash/'

const DASHES = ['terminal', 'speed', 'route', 'tour', 'classic', 'photo']
const T = {
  en: {
    title: 'DAASH: Android Auto on your motorbike’s dash', other: 'ไทย', otherHref: 'th/', skip: 'Skip to the page',
    h1: 'Android Auto on your motorbike’s dash',
    lead: 'Maps, music and voice over Wi‑Fi, or one of six dashboards made to be read at a glance. Free, with no ads and no account.',
    get: 'Download for Android', source: 'Source on GitHub', pick: 'Choose a dashboard',
    dashes: { terminal: ['Terminal', 'How is everything? Speed, revs, temperature, fuel, tyres, trip and the next turn at once.'], route: ['Route', 'Where do I turn? The next turn, how far it is and the road’s name.'], classic: ['Classic', 'Can I just ride? A round speedometer and rev counter with needles.'], tour: ['Tour', 'How is the day going? Hours ridden, time until sunset, tyres and phone battery.'], speed: ['Speed', 'How fast am I going? Only your speed, as big as it fits.'], photo: ['Photo', 'Is this my bike? Your own picture, with only what every ride needs.'] },
    example: 'Example readings. The bike’s own readings are for the Zontes 368 and 703.',
    powerH: 'About half the battery use on a ride', powerP: 'While a dashboard is on the bike, Android Auto stops drawing the map nobody sees. Spoken directions and the next turn go on.',
    before: 'Android Auto drawing behind the dashboard', after: 'Android Auto paused', powerNote: 'How fast the phone uses power; lower is better. With a 5,000 mAh battery that is about 7% an hour before and 3.5% now. Averages from one phone with its screen off, on a Zontes 368G, over 33 and 15 minutes on 26 December 2026. Yours will differ.',
    bikesH: 'If your dash shows a QR code, try it', bikesP: 'DAASH works with dashes that pair by a MotoPlay, EasyConnect or Carbit QR code. Riders have confirmed these makes with DAASH or the apps it comes from:',
    bikesLink: 'See every model', zontes: 'On the Zontes 368 and 703 it can also show the bike’s own revs, temperature, fuel and tyres. Only the 368G is tested by us; on the others, compare them with the bike’s dash first.',
    appH: 'An app you can use with gloves on',
    shots: [['app-dash', 'Choose what the dash shows, and connect.'], ['app-ride', 'Set off for Home or Work, or look back at your rides.'], ['app-again', 'Ride one again with Google Maps.']],
    startH: 'Ready in a few minutes',
    steps: [['Install the app', 'Download the file that ends in .apk and open it. Android asks once to allow it.'], ['Follow the short guide', 'It asks for the permissions and helps you start Android Auto.'], ['Scan the code on your dash', 'Open phone mirroring on the bike, scan, and tap Connect. Next time you only tap Connect.']],
    need: 'You need a 64-bit phone with Android 10 or newer.',
    warn: 'DAASH isn’t on the Play Store, so Play Protect may warn that it doesn’t know the app.',
    getH: 'Take it for a ride', safe: 'Set your destination before you ride off, and keep your eyes on the road.',
    credit: `Free software under the AGPL‑3.0, built on <a href="https://github.com/zanderp/open-cfmoto">OpenCfMoto</a> and <a href="https://github.com/mgb1982/ridescreen-aa">RideScreen AA</a>. Not made or endorsed by Google or any bike maker. Android Auto and Google Maps are trademarks of Google LLC.`,
    links: { bikes: 'Supported bikes', privacy: 'Privacy', issues: 'Report a problem' },
  },
  th: {
    title: 'DAASH: Android Auto บนหน้าจอรถมอเตอร์ไซค์', other: 'English', otherHref: '../', skip: 'ข้ามไปที่เนื้อหา',
    h1: 'Android Auto บนหน้าจอรถมอเตอร์ไซค์ของคุณ',
    lead: 'แผนที่ เพลง และสั่งงานด้วยเสียงผ่าน Wi‑Fi หรือเลือกแดชบอร์ด 6 แบบที่ชำเลืองก็อ่านรู้เรื่อง ใช้ฟรี ไม่มีโฆษณา ไม่ต้องสมัครสมาชิก',
    get: 'ดาวน์โหลดสำหรับ Android', source: 'ซอร์สโค้ดบน GitHub', pick: 'เลือกแดชบอร์ด',
    dashes: { terminal: ['เทอร์มินัล', 'ดูทุกอย่างพร้อมกัน ทั้งความเร็ว รอบเครื่อง อุณหภูมิ น้ำมัน ลมยาง ทริป และจุดเลี้ยวถัดไป'], route: ['เส้นทาง', 'เลี้ยวตรงไหน บอกจุดเลี้ยวถัดไป ระยะทาง และชื่อถนน'], classic: ['คลาสสิก', 'มาตรวัดความเร็วและรอบเครื่องแบบเข็มทรงกลม'], tour: ['ออกทริป', 'ขี่มานานแค่ไหน อีกนานไหมกว่าพระอาทิตย์ตก ลมยาง และแบตมือถือ'], speed: ['ความเร็ว', 'แสดงแค่ความเร็ว ตัวใหญ่ที่สุดเท่าที่จอจะพอ'], photo: ['รูปของฉัน', 'รูปของคุณเอง มีแค่ข้อมูลที่ต้องใช้ทุกครั้งที่ขี่'] },
    example: 'ตัวเลขในภาพเป็นตัวอย่าง ข้อมูลจากตัวรถใช้ได้กับ Zontes 368 และ 703',
    powerH: 'ใช้แบตแค่ครึ่งเดียว', powerP: 'ขณะที่แดชบอร์ดอยู่บนหน้าจอรถ Android Auto จะหยุดวาดแผนที่ที่ไม่มีใครเห็น แต่เสียงนำทางและจุดเลี้ยวถัดไปยังทำงานตามปกติ',
    before: 'Android Auto วาดแผนที่อยู่หลังแดชบอร์ด', after: 'พัก Android Auto', powerNote: 'อัตราการใช้ไฟของมือถือ ยิ่งน้อยยิ่งดี ถ้าแบต 5,000 mAh จะใช้ราว 7% ต่อชั่วโมงแบบเดิม และราว 3.5% ในตอนนี้ เป็นค่าเฉลี่ยจากมือถือหนึ่งเครื่องที่ปิดหน้าจอ ใช้กับ Zontes 368G วัดนาน 33 นาทีและ 15 นาที เมื่อวันที่ 26 ธันวาคม 2026 เครื่องของคุณอาจต่างจากนี้',
    bikesH: 'ถ้าหน้าจอรถมีคิวอาร์โค้ด ลองได้เลย', bikesP: 'DAASH ใช้กับหน้าจอรถที่จับคู่ด้วยคิวอาร์โค้ดของ MotoPlay, EasyConnect หรือ Carbit ยี่ห้อเหล่านี้มีคนใช้ได้จริงแล้ว ทั้งกับ DAASH หรือแอปต้นทาง:',
    bikesLink: 'ดูทุกรุ่น', zontes: 'สำหรับ Zontes 368 และ 703 ยังแสดงรอบเครื่อง อุณหภูมิ น้ำมัน และลมยางจากตัวรถได้ด้วย เราทดสอบเองเฉพาะรุ่น 368G รุ่นอื่นให้เทียบกับหน้าจอรถก่อน',
    appH: 'แอปที่ใส่ถุงมือก็กดได้',
    shots: [['app-dash', 'เลือกสิ่งที่จะแสดงบนหน้าจอรถ แล้วเชื่อมต่อ'], ['app-ride', 'นำทางกลับบ้านหรือไปที่ทำงาน และดูทริปที่ผ่านมา'], ['app-again', 'ขี่เส้นทางเดิมอีกครั้งด้วย Google Maps']],
    startH: 'พร้อมใช้ในไม่กี่นาที',
    steps: [['ติดตั้งแอป', 'ดาวน์โหลดไฟล์ที่ลงท้ายด้วย .apk แล้วเปิด Android จะขออนุญาตครั้งเดียว'], ['ทำตามคู่มือสั้นๆ ในแอป', 'แอปจะขอสิทธิ์ที่จำเป็น และช่วยเปิด Android Auto'], ['สแกนคิวอาร์โค้ดบนหน้าจอรถ', 'เปิดหน้าเชื่อมต่อมือถือบนรถ สแกน แล้วแตะ “เชื่อมต่อ” ครั้งต่อไปแตะ “เชื่อมต่อ” อย่างเดียว']],
    need: 'ใช้กับมือถือ 64 บิตที่เป็น Android 10 ขึ้นไป',
    warn: 'DAASH ไม่ได้อยู่บน Play Store ดังนั้น Play Protect อาจเตือนว่าไม่รู้จักแอปนี้',
    getH: 'ลองเอาไปขี่ดู', safe: 'ตั้งจุดหมายให้เสร็จก่อนออกรถ และมองถนนเสมอ',
    credit: `ซอฟต์แวร์เสรีภายใต้สัญญาอนุญาต AGPL‑3.0 พัฒนาต่อจาก <a href="https://github.com/zanderp/open-cfmoto">OpenCfMoto</a> และ <a href="https://github.com/mgb1982/ridescreen-aa">RideScreen AA</a> ไม่ได้จัดทำหรือรับรองโดย Google หรือผู้ผลิตรถรายใด Android Auto และ Google Maps เป็นเครื่องหมายการค้าของ Google LLC`,
    links: { bikes: 'รถที่รองรับ', privacy: 'ความเป็นส่วนตัว', issues: 'แจ้งปัญหา' },
  },
}
const MAKES = ['CFMoto', 'Zontes', 'Voge', 'Benelli', 'QJ Motor', 'Moto Morini', 'Morbidelli', 'Rieju']

const css = `
@font-face{font-family:Aun;src:url(BASEfonts/aun_sans_medium.ttf);font-weight:500;font-display:swap}
@font-face{font-family:Aun;src:url(BASEfonts/aun_sans_bold.ttf);font-weight:700;font-display:swap}
:root{color-scheme:light dark;--blue:#06296a;--sky:#d3e3fd;--bg:light-dark(#fff,#0f1013);--ink:light-dark(#0e0f12,#eceef2);--soft:light-dark(#3a3d44,#b9bdc6);--tile:light-dark(#eef2fa,#1c1e23);--link:light-dark(#0a48ae,#a8c7fa)}
*{box-sizing:border-box;min-width:0}html{scroll-behavior:smooth}
body{margin:0;background:var(--bg);color:var(--ink);font:500 17px/1.6 Aun,system-ui,sans-serif;overflow-x:clip}
h1,h2,h3,p,ol,ul,figure{margin:0;padding:0}h1,h2,h3{font-weight:700;line-height:1.15;text-wrap:balance}
h1{font-size:clamp(28px,4vw,44px)}h2{font-size:clamp(28px,3.8vw,42px)}h3{font-size:20px}
a{color:var(--link)}a:focus-visible,button:focus-visible{outline:3px solid #ffc93c;outline-offset:3px}
.band{padding:clamp(48px,7vw,96px) max(5vw,20px)}.in{max-width:1120px;margin:auto}
.blue{background:var(--blue);color:#fff}.blue a{color:#fff}
.skip{position:absolute;left:-999px}.skip:focus{left:16px;top:16px;background:#fff;color:#000;padding:8px 16px;z-index:9}
nav{display:flex;align-items:center;justify-content:flex-end;gap:24px;padding:16px 0 0}nav a{display:inline-flex;align-items:center;min-height:44px;text-decoration:none}nav a:hover{text-decoration:underline}
.hero{padding:0;overflow-x:clip}.top{background:var(--blue);color:#fff;padding:0 max(5vw,20px)}.top a{color:#fff}.show{padding:0 max(5vw,20px) clamp(40px,5vw,64px)}.stage{position:relative}.stage::before{content:'';position:absolute;inset:-1px -50vw 45%;background:var(--blue)}.stage>*{position:relative}
.say{padding:clamp(8px,1.4vw,20px) 0 clamp(32px,4vw,56px);display:grid;gap:20px}.say h1{max-width:820px}.logo{display:block;width:min(100%,800px);height:auto;margin:clamp(4px,1vw,12px) 0 4px}.say p{font-size:clamp(18px,2vw,21px);color:#e3ecfb;max-width:62ch}
.go{display:flex;flex-wrap:wrap;gap:12px 24px;align-items:center;margin-top:8px}
.btn{display:inline-flex;align-items:center;min-height:56px;padding:0 30px;border-radius:28px;background:#fff;color:#06296a!important;font-weight:700;font-size:18px;text-decoration:none}.btn:hover{background:var(--sky)}
.dash{background:#08090b;border-radius:clamp(18px,3vw,36px);padding:clamp(12px,2.4vw,30px);box-shadow:inset 0 2px 0 #3a3f48,inset 0 0 0 2px #1d2026,0 30px 60px -24px rgba(4,20,54,.6)}
.dash img{display:block;width:100%;height:auto;aspect-ratio:960/401;border-radius:clamp(6px,1vw,12px)}
.tabs{display:flex;flex-wrap:wrap;gap:8px;margin-top:20px}.tabs button{min-height:48px;padding:0 20px;border:1px solid light-dark(#5f636b,#8e9199);border-radius:24px;background:none;color:var(--link);font:700 16px Aun,system-ui,sans-serif;cursor:pointer}.tabs button[aria-pressed=true]{background:light-dark(#d3e3fd,#284777);border-color:var(--link);color:var(--ink)}
.about{margin-top:16px;font-size:19px;min-height:3.2em}.small{font-size:15px;color:var(--soft)}
.power{display:grid;gap:36px}.power>div:first-child{display:grid;gap:14px;max-width:760px}
.bar{display:grid;gap:8px;margin-bottom:22px}.bar span{display:flex;align-items:center;justify-content:flex-end;height:72px;padding:0 20px;border-radius:12px;background:light-dark(#c2d0ea,#3d434f);font-weight:700;font-size:clamp(22px,3vw,32px);white-space:nowrap}.bar.now span{background:#ffc93c;color:#0e0f12}
.makes{display:flex;flex-wrap:wrap;gap:4px 32px;list-style:none;margin:28px 0;font-weight:700;font-size:clamp(24px,3.4vw,38px);line-height:1.35}
.two{display:grid;gap:20px;max-width:760px}
.sky{background:var(--tile)}.shots{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:clamp(20px,4vw,56px);margin-top:44px}.shots img{display:block;width:100%;height:auto;border-radius:clamp(18px,2.4vw,30px);border:clamp(5px,.7vw,9px) solid light-dark(#0b0c0f,#3d434f)}.shots figcaption{margin-top:16px;font-size:18px}
.steps{display:grid;grid-template-columns:repeat(3,minmax(0,1fr));gap:32px;margin:40px 0;padding:0;list-style-position:inside}.steps li{border-top:4px solid var(--link);padding-top:18px}.steps li::marker{font-weight:700;font-size:20px}.steps h3{display:inline}.steps p{margin-top:8px;color:var(--soft)}
.end{text-align:center}.end .in{display:grid;gap:20px;justify-items:center}footer{padding:36px max(5vw,20px) 48px}footer .in{display:grid;gap:16px}footer ul{display:flex;flex-wrap:wrap;gap:4px 28px;list-style:none}footer li a{display:inline-flex;min-height:44px;align-items:center}
@media(max-width:720px){.shots{display:flex;overflow-x:auto;scroll-snap-type:x mandatory;margin-inline:-20px;padding:0 20px 8px}.shots figure{flex:0 0 72%;scroll-snap-align:center}.steps{grid-template-columns:minmax(0,1fr)}nav{gap:18px}}
@media(prefers-reduced-motion:reduce){html{scroll-behavior:auto}}`

function page(lang) {
  const t = T[lang], base = lang === 'en' ? '' : '../', doc = (p) => `${repo}/blob/main/${p}`
  const get = `<a class="btn" data-get href="${latest}">${t.get}</a>`
  return `<!doctype html>
<html lang="${lang}">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width">
<title>${t.title}</title>
<meta name="description" content="${t.lead}">
<meta property="og:title" content="${t.title}"><meta property="og:description" content="${t.lead}"><meta property="og:type" content="website">
<meta property="og:url" content="${url}${lang === 'en' ? '' : 'th/'}"><meta property="og:image" content="${url}og.png"><meta property="og:image:width" content="1280"><meta property="og:image:height" content="640"><meta property="og:image:alt" content="${t.title}">
<meta name="twitter:card" content="summary_large_image">
<link rel="canonical" href="${url}${lang === 'en' ? '' : 'th/'}"><link rel="alternate" hreflang="en" href="${url}"><link rel="alternate" hreflang="th" href="${url}th/">
<link rel="icon" href="${base}icon.svg" type="image/svg+xml">
<style>${css.replaceAll('BASE', base)}</style>
</head>
<body>
<a class="skip" href="#main">${t.skip}</a>
<header class="hero"><div class="top"><div class="in">
<nav><a href="${repo}">GitHub</a><a href="${t.otherHref}" lang="${lang === 'en' ? 'th' : 'en'}">${t.other}</a></nav>
<div class="say"><img class="logo" src="${base}logo.svg" width="3540" height="1108" alt="DAASH"><h1>${t.h1}</h1><p>${t.lead}</p><div class="go">${get}<a href="${repo}">${t.source}</a></div></div></div></div>
<div class="show"><div class="in"><div class="stage"><div class="dash"><img id="dash" src="${base}img/terminal.png" width="960" height="401" alt="${t.dashes.terminal[0]}: ${t.dashes.terminal[1]}"></div></div>
<div class="tabs" role="group" aria-label="${t.pick}">${DASHES.map((d, i) => `<button type="button" data-dash="${d}" data-about="${t.dashes[d][1]}" aria-pressed="${i === 0}">${t.dashes[d][0]}</button>`).join('')}</div>
<p class="about" id="about" aria-live="polite">${t.dashes.terminal[1]}</p>
<p class="small">${t.example}</p>
</div></div></header>
<main id="main">
<section class="band sky"><div class="in power"><div><h2>${t.powerH}</h2><p>${t.powerP}</p></div>
<div><div class="bar">${t.before}<span style="width:100%">1,390 mW</span></div><div class="bar now">${t.after}<span style="width:49%">680 mW</span></div><p class="small">${t.powerNote}</p></div></div></section>
<section class="band"><div class="in"><div class="two"><h2>${t.bikesH}</h2><p>${t.bikesP}</p></div>
<ul class="makes">${MAKES.map((m) => `<li>${m}</li>`).join('')}</ul>
<div class="two"><p>${t.zontes}</p><p><a href="${doc('docs/SUPPORTED-BIKES.md')}">${t.bikesLink}</a></p></div></div></section>
<section class="band sky"><div class="in"><h2>${t.appH}</h2>
<div class="shots">${t.shots.map(([f, c]) => `<figure><picture><source media="(prefers-color-scheme: dark)" srcset="${base}img/${f}-${lang}-dark.webp"><img src="${base}img/${f}-${lang}-light.webp" width="540" height="1090" loading="lazy" alt=""></picture><figcaption>${c}</figcaption></figure>`).join('')}</div></div></section>
<section class="band"><div class="in"><h2>${t.startH}</h2>
<ol class="steps">${t.steps.map(([h, p]) => `<li><h3>${h}</h3><p>${p}</p></li>`).join('')}</ol>
<div class="two"><p>${t.need}</p><p class="small">${t.warn}</p></div></div></section>
<section class="band blue end"><div class="in"><h2>${t.getH}</h2>${get}<p>${t.safe}</p></div></section>
</main>
<footer><div class="in"><ul><li><a href="${repo}">GitHub</a></li><li><a href="${doc('docs/SUPPORTED-BIKES.md')}">${t.links.bikes}</a></li><li><a href="${doc('PRIVACY.md')}">${t.links.privacy}</a></li><li><a href="${repo}/issues">${t.links.issues}</a></li></ul><p class="small">${t.credit}</p></div></footer>
<script>{
const img = document.getElementById('dash'), about = document.getElementById('about'), tabs = document.querySelectorAll('[data-dash]')
tabs.forEach((b) => b.onclick = () => { tabs.forEach((o) => o.setAttribute('aria-pressed', o === b)); img.src = '${base}img/' + b.dataset.dash + '.png'; img.alt = b.textContent + ': ' + b.dataset.about; about.textContent = b.dataset.about })
// Straight to the newest APK; without an answer the links go to the release's page.
fetch('https://api.github.com/repos/artiya4u/daash/releases/latest').then((r) => r.ok ? r.json() : null).then((r) => {
  const apk = r && r.assets.find((a) => a.name.endsWith('.apk')); if (!apk) return
  document.querySelectorAll('[data-get]').forEach((a) => { a.href = apk.browser_download_url; a.append(' ' + r.tag_name) })
}).catch(() => {})
}</script>
</body>
</html>
`
}

rmSync(out, { recursive: true, force: true }); mkdirSync(join(out, 'th'), { recursive: true })
cpSync(join(here, 'img'), join(out, 'img'), { recursive: true })
cpSync(join(here, 'og.png'), join(out, 'og.png'))   // shown when a link is shared; made from og.html
for (const d of DASHES) cpSync(join(root, 'docs/screenshots', d + '.png'), join(out, 'img', d + '.png'))
for (const f of ['medium', 'bold']) cpSync(join(root, `app/src/main/res/font/aun_sans_${f}.ttf`), join(out, 'fonts', `aun_sans_${f}.ttf`))
cpSync(join(root, 'licenses/OFL-AunSans.txt'), join(out, 'fonts/OFL-AunSans.txt'))
cpSync(join(root, 'docs/icon.svg'), join(out, 'icon.svg')); cpSync(join(root, 'docs/wordmark.svg'), join(out, 'logo.svg'))
writeFileSync(join(out, 'index.html'), page('en')); writeFileSync(join(out, 'th/index.html'), page('th')); writeFileSync(join(out, '.nojekyll'), '')
