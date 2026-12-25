// Tests Mod-BAN with Mineflayer bots on local Paper servers.
//   node tests/run-tests.js <langs.json> <packetevents.jar> [version...]
// langs.json holds the real language files of real mods: { modId: [[version, {key: text}], ...] }.
// A bot with a language file answers anvil names the way the game's anvil screen does.
const fs = require('fs')
const path = require('path')
const { createRequire } = require('module')
const ROOT = path.resolve(__dirname, '..')
const lms = createRequire(path.resolve(ROOT, '..', 'LastManStanding', 'tests', 'bots', 'x.js'))
const { TestServer } = lms('./lib/server')
const mineflayer = lms('mineflayer')
const nbt = lms('prismarine-nbt')
const sleep = ms => new Promise(resolve => setTimeout(resolve, ms))
const LANGS = JSON.parse(fs.readFileSync(process.argv[2]))
const PE = process.argv[3]
const JAR = path.join(ROOT, 'build/libs/Mod-BAN-2.0.0.jar')
const VERSIONS = { '1.21.1': [25601, '1.21.1'], '1.21.11': [25602, '1.21.11'], '26.1.2': [25603, '26.1'] }

const flat = (c, lang) => {
  if (c == null) return ''
  if (typeof c !== 'object') return String(c)
  if (Array.isArray(c)) return c.map(x => flat(x, lang)).join('')
  const own = c.translate !== undefined ? (lang[c.translate] ?? c.fallback ?? c.translate) : (c.text ?? c[''] ?? '')
  return own + (c.extra ? flat(c.extra, lang) : '')
}

// opts: lang, brand, channels, silent (never answers), shield (hides translations), raw (custom answer)
function join (name, port, version, opts = {}) {
  return new Promise((resolve, reject) => {
    const bot = mineflayer.createBot({ host: '127.0.0.1', port, username: name, auth: 'offline', version, hideErrors: true, brand: opts.brand || 'vanilla' })
    const s = { bot, name, windows: 0, answers: [], chat: [], kicked: null, leaked: 0 }
    const open = new Map()
    bot._client.on('open_window', p => { if (p.windowId === 125) { open.set(125, p.inventoryType); s.type = p.inventoryType; s.windows++ } })
    bot._client.on('close_window', p => { open.delete(p.windowId) })
    bot._client.on('window_items', p => {
      if (p.windowId !== 125 || !open.has(125) || opts.silent) return
      const comp = (p.items[0].components || []).find(c => c.type === 'custom_name')
      if (!comp) { s.bad = JSON.stringify(p.items[0]); return }
      const text = flat(typeof comp.data === 'string' ? comp.data : nbt.simplify(comp.data), opts.shield ? {} : (opts.lang || {})).slice(0, 50)
      s.answers.push(text)
      const send = opts.raw ? opts.raw(text) : text
      if (send != null) bot._client.write('name_item', { name: send })
    })
    bot.on('message', m => s.chat.push(m.toString()))
    bot.on('kicked', r => { s.kicked = typeof r === 'string' ? r : JSON.stringify(r) })
    bot.on('end', () => { s.ended = true; if (!s.kicked) s.kicked = s.kicked || null; resolve(s) })
    bot.on('error', () => {})
    bot.once('spawn', () => {
      for (const c of opts.channels || []) bot._client.write('custom_payload', { channel: 'minecraft:register', data: Buffer.from(c) })
      resolve(s)
    })
    setTimeout(() => reject(new Error(name + ' never spawned')), 30000)
  })
}

async function run (version) {
  const [port, client] = VERSIONS[version]
  const dir = path.resolve(ROOT, '..', 'PaperTestServer', version)
  const plugins = path.join(dir, 'plugins')
  for (const f of fs.readdirSync(plugins)) if (/^(Wormholes|LastManStanding|Mod-BAN|ServerSideAntiCheat|packetevents)/.test(f)) fs.rmSync(path.join(plugins, f), { recursive: true })
  fs.copyFileSync(JAR, path.join(plugins, 'Mod-BAN-test.jar')); fs.copyFileSync(PE, path.join(plugins, 'packetevents.jar'))
  // settings left behind by 1.0, with an ID that doesn't exist
  fs.mkdirSync(path.join(plugins, 'ServerSideAntiCheat'))
  fs.writeFileSync(path.join(plugins, 'ServerSideAntiCheat', 'config.yml'), 'kick-message: "&cOLD MESSAGE %reason%"\nbanned-brands: [meteor, wurst]\nbanned-channels: ["litematica:main"]\nbanned-mod-ids: [freecam, wi-freecam, easy-freecam, tweakeroo, xaeros-minimap, xaeros-world-map, journeymap]\n')
  const yml = path.join(dir, 'bukkit.yml'); fs.writeFileSync(yml, fs.readFileSync(yml, 'utf8').replace(/connection-throttle: \d+/, 'connection-throttle: -1'))
  const server = new TestServer({ version, dir, port })
  const results = []
  const check = (c, m) => { if (!c) throw new Error(m) }
  const test = async (name, fn) => {
    const t = Date.now(); let e
    try { await fn() } catch (x) { e = x.message }
    results.push([name, !e, e]); console.log(`[${version}] ${e ? 'FAIL' : 'PASS'} ${name} (${((Date.now() - t) / 1000).toFixed(1)}s)${e ? ' - ' + e : ''}`)
  }
  const con = async (c, re, ms = 8000) => { const m = server.mark(); server.cmd(c); return re ? server.waitFor(re, ms, m) : sleep(300) }
  let n = 0
  const enter = (opts) => join(`P${++n}_${Math.floor(Math.random() * 999)}`, port, client, opts)
  const all = async (list, wait = 5000) => { const s = await Promise.all(list.map(enter)); await sleep(wait); return s }
  const leave = async list => { for (const s of [].concat(list)) if (!s.ended) s.bot.quit(); await sleep(400) }

  await server.start()
  const op = await join('Admin', port, client); server.cmd('op Admin'); await sleep(1500)

  await test('settings from 1.0 are kept, and a wrong ID is explained', async () => {
    check(/OLD MESSAGE/.test(fs.readFileSync(path.join(plugins, 'Mod-BAN', 'config.yml'), 'utf8')), 'old config not copied')
    await server.waitFor(/Can't detect 'wi-freecam': there is no project/, 15000, 0)
  })
  await test('vanilla players and players with harmless mods are never kicked', async () => {
    const harmless = ['sodium', 'iris', 'jade', 'modmenu', 'jei', 'appleskin', 'sound-physics-remastered', 'litematica']
    const s = await all([{}, ...harmless.map(m => ({ lang: LANGS[m][0][1], brand: 'fabric' }))])
    for (const p of s) { check(!p.kicked && !p.ended, `${p.name} was kicked: ${p.kicked}`); check(p.windows >= 8, 'was never checked (' + p.windows + ') ' + (p.bad || '')) }
    check(s[0].type === 8, 'menu type is ' + s[0].type)
    await leave(s)
  })
  await test('every banned mod is caught, in new and older releases', async () => {
    const want = { freecam: 'Freecam', 'easy-freecam': 'Freecam', tweakeroo: 'Tweakeroo', 'xaeros-minimap': "Xaero's Minimap", 'xaeros-world-map': "Xaero's World Map", journeymap: 'JourneyMap' }
    const list = Object.entries(want).flatMap(([id, name]) => LANGS[id].map(([v, lang]) => ({ id, name, v, lang, brand: 'fabric' })))
    const s = await all(list)
    s.forEach((p, i) => check(p.kicked && p.kicked.includes(list[i].name) && p.kicked.includes('OLD MESSAGE'), `${list[i].id} ${list[i].v}: ${p.kicked}`))
  })
  await test('two mods at once are both named', async () => {
    const [p] = await all([{ lang: { ...LANGS.freecam[0][1], ...LANGS.journeymap[0][1] } }])
    check(/Freecam/.test(p.kicked) && /JourneyMap/.test(p.kicked), p.kicked)
  })
  await test('client brand and mod channel', async () => {
    const s = await all([{ brand: 'Meteor Client' }, { channels: ['litematica:main'] }, { channels: ['some:thing\0litematica:main'] }, { brand: 'fabric', channels: ['litematica:mainly'] }])
    check(/client meteor/.test(s[0].kicked), 'brand: ' + s[0].kicked); check(/litematica:main/.test(s[1].kicked) && /litematica:main/.test(s[2].kicked), 'channel: ' + s[1].kicked)
    check(!s[3].kicked, 'a similar channel was kicked'); await leave(s)
  })
  await test('staff are told', async () => check(op.chat.some(c => /\[Mod-BAN\] P\d+.* was kicked for: .*Tweakeroo/.test(c)), op.chat.slice(-3).join(' | ')))
  await test('a missing, hidden or strange answer is never a reason to kick', async () => {
    const s = await all([{ silent: true }, { shield: true, lang: LANGS.freecam[0][1] }, { raw: t => t.slice(0, 7) }, { raw: t => 'Zz' + t }, { raw: () => '' }], 17500)
    for (const p of s) check(!p.kicked && !p.ended, `${p.name}: ${p.kicked}`)
    check(s[0].windows >= 24, 'no retries for a silent game: ' + s[0].windows)
    await leave(s)
  })
  await test('renaming in a real anvil still works', async () => {
    const s = await enter({}); await sleep(3500)
    const b = s.bot; const p = b.entity.position.floored()
    server.cmd(`xp add ${s.name} 30 levels`); server.cmd(`setblock ${p.x + 1} ${p.y} ${p.z} anvil`); server.cmd(`give ${s.name} stone 1`); await sleep(900)
    const item = b.inventory.items().find(i => i.name === 'stone'); check(item, 'no item')
    const anvil = await b.openAnvil(b.blockAt(p.offset(1, 0, 0)))
    b._client.write('name_item', { name: 'x' }); await sleep(200)
    await anvil.rename(item, 'My Stone'); await sleep(500)
    await con(`data get entity ${s.name} Inventory`, /My Stone/); await leave(s)
  })
  await test('an open chest is not closed by a check', async () => {
    const s = await enter({}); await sleep(3500)
    const p = s.bot.entity.position.floored(); server.cmd(`setblock ${p.x} ${p.y} ${p.z + 1} chest`); await sleep(500)
    const chest = await s.bot.openContainer(s.bot.blockAt(p.offset(0, 0, 1))); const before = s.windows
    server.cmd(`modban check ${s.name}`); await sleep(2500)
    check(s.windows === before, 'checked while a chest was open'); const m = server.mark(); chest.close()
    await server.waitFor(/No banned mods found/, 5000, m); await leave(s)
  })
  await test('/modban add, remove, list and check, also with a pasted address', async () => {
    await con('modban add https://modrinth.com/mod/litematica', /Litematica is now banned/, 40000)
    const [p] = await all([{ lang: LANGS.litematica[0][1] }]); check(/Litematica/.test(p.kicked), 'not kicked: ' + p.kicked)
    await con('modban add litematica', /already banned/)
    await con('modban add this-mod-does-not-exist-123', /was not added/, 15000)
    await con('modban add no..id', /was not added/)
    await con('modban remove litematica', /allowed again/)
    const [q] = await all([{ lang: LANGS.litematica[0][1] }]); check(!q.kicked, 'still kicked'); await leave(q)
    await con('modban list', /wi-freecam.*can't be detected/)
    const cfg = fs.readFileSync(path.join(plugins, 'Mod-BAN', 'config.yml'), 'utf8'); check(/journeymap/.test(cfg) && !/- litematica$/m.test(cfg), 'config list is wrong')
  })
  await test('alert mode only tells staff, and /modban check shows what was found', async () => {
    const f = path.join(plugins, 'Mod-BAN', 'config.yml')
    fs.writeFileSync(f, fs.readFileSync(f, 'utf8') + '\naction: alert\nother-mods:\n  Meteor Client: key.meteor-client.open-gui\n'); await con('modban reload', /reloaded/)
    const s = await all([{ lang: LANGS.freecam[0][1] }, { lang: { 'key.meteor-client.open-gui': 'Open GUI' } }])
    check(!s[0].kicked && !s[1].kicked, 'kicked in alert mode')
    check(op.chat.some(c => c.includes(`${s[0].name} is using: Freecam`)) && op.chat.some(c => c.includes(`${s[1].name} is using: Meteor Client`)), 'staff not told')
    await con(`modban check ${s[0].name}`, /Banned mods found: Freecam/)
    await con(`modban check ${op.name}`, /No banned mods found/); check(!s[0].kicked, 'check kicked')
    await leave(s)
  })
  await test('normal players cannot use /modban, and do not see alerts', async () => {
    const [p] = await all([{}], 500); p.bot.chat('/modban remove freecam'); await sleep(700)
    await con('modban list', /Freecam/); check(!p.chat.some(c => /allowed again|Mod-BAN\]/.test(c)), 'has access'); await leave(p)
  })
  await test('no errors in the server log', async () => {
    const bad = server.log.filter(x => /(modban|Mod-BAN|serverside|packetevents)/i.test(x) && /(ERROR|SEVERE|Exception|\bat )/.test(x))
    check(!bad.length, bad.slice(0, 3).join(' | '))
  })
  await leave(op); await server.stop()
  await test('modban.bypass skips the check, and settings survive a restart', async () => {
    fs.writeFileSync(path.join(dir, 'permissions.yml'), 'test.all:\n  default: true\n  children:\n    modban.bypass: true\n')
    const s2 = new TestServer({ version, dir, port })
    try {
      await s2.start(); const [p] = await all([{ lang: LANGS.freecam[0][1], brand: 'meteor' }], 4000)
      check(!p.kicked && !p.windows, `kicked: ${p.kicked}, windows ${p.windows}`)
      const m = s2.mark(); s2.cmd('modban list'); await s2.waitFor(/JourneyMap/, 5000, m); await leave(p)
    } finally { fs.writeFileSync(path.join(dir, 'permissions.yml'), '{}\n'); await s2.stop() }
  })
  return results
}
const wanted = process.argv.slice(4).length ? process.argv.slice(4) : Object.keys(VERSIONS)
setTimeout(() => { console.log('TIMED OUT'); process.exit(2) }, 280000).unref()
Promise.all(wanted.map(v => run(v).then(r => [v, r], e => [v, [['run', false, e.stack]]]))).then(all => {
  let failed = 0
  for (const [v, r] of all) { const f = r.filter(x => !x[1]); failed += f.length; console.log(`${v}: ${r.length - f.length}/${r.length} passed`) }
  process.exit(failed ? 1 : 0)
})
