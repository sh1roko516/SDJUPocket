// Run with node --test tools/station/projection.test.mjs. No browser profile or network.
import { readFileSync } from 'node:fs'
import { runInNewContext } from 'node:vm'
import { test } from 'node:test'
import assert from 'node:assert/strict'

const script = readFileSync(new URL('../../app/src/main/assets/station.js', import.meta.url), 'utf8')
const origin = 'https://pages-fast.m.taobao.com'
const visible = { getClientRects: () => [{}] }
function fixture(path, overrides = {}) {
  const location = { origin, pathname: path }
  const document = { getElementById: () => null, body: { innerText: '' }, querySelectorAll: () => [], querySelector: () => null, ...overrides }
  const window = {}
  const query = runInNewContext(script, {
    window, top: window, document, location, URL,
    innerHeight: 700, innerWidth: 360, getComputedStyle: () => ({ visibility: 'visible' }),
  })
  return { query: (phase = 'start', number = '') => query(path, number, phase), location }
}

test('a login challenge blocks previously rendered data', () => {
  const frame = { ...visible, src: 'https://login.m.taobao.com/login.htm',
    getBoundingClientRect: () => ({ left: 5, top: 20, right: 325, bottom: 620, width: 320, height: 600 }) }
  const f = fixture('/identity-code', { querySelectorAll: () => [frame] })
  assert.equal(f.query().kind, 'login')
  f.location.origin = 'https://pages-fast.m.taobao.com.example.org'
  assert.equal(f.query(), null)
})

test('only a loaded inline barcode can be projected', () => {
  let src = 'https://example.org/tracking.png'
  const img = { ...visible, complete: false, naturalWidth: 250, getAttribute: () => src }
  const { query } = fixture('/identity-code', { querySelector: () => img })
  assert.equal(query(), null)
  img.complete = true
  assert.equal(query().kind, 'unsupported')
  src = 'data:image/png;base64,bW9jaw=='
  assert.equal(query().image, 'bW9jaw==')
})

test('request only the pending tab, distinguish loading, empty and actual rows', () => {
  let taps = 0, empty = null
  const tab = { ...visible, innerText: '待取件', className: 'tabItem--mock', click() { taps++ } }
  const rows = []
  const { query } = fixture('/home', {
    querySelectorAll: sel => sel.includes('tabItem') ? [tab] : sel.includes('package-item') ? rows : empty && sel.includes('empty') ? [empty] : [],
  })
  assert.equal(query().kind, 'selecting')
  assert.equal(query('selecting'), null)
  assert.equal(taps, 1)
  tab.className += ' tabItemActive--mock'
  assert.equal(query('selecting'), null)
  empty = { ...visible, innerText: '暂无待取包裹', querySelector: () => null }
  assert.equal(query().rows.length, 0)
  rows.push({ ...visible, dataset: { role: 'station' }, querySelector: () => ({ innerText: '东门示例站' }) })
  rows.push({ ...visible, dataset: { role: 'package-item' }, querySelector: sel =>
    sel.includes('title--') ? { innerText: 'A-123' } : sel.includes('desc--') ? { innerText: '示例快递' } : null })
  assert.deepEqual({ ...query().rows[0] }, { station: '东门示例站', title: 'A-123', detail: '示例快递' })
  tab.innerText = '待取件 (3)'
  assert.equal(query(), null)
  tab.innerText = '待取件 1'
  assert.equal(query().rows.length, 1)
  tab.innerText = '待取件'
  rows.push(...Array(100).fill(rows[1]))
  const limited = query()
  assert.equal(limited.rows.length, 100)
  assert.equal(limited.limited, true)
})

test('the explicit add action submits once and only for the confirmed number', () => {
  let taps = 0
  const submit = { ...visible, innerText: '搜索并添加 123456', dataset: {},
    querySelector: () => ({ innerText: '123456' }), click() { taps++ } }
  const root = { querySelector: () => submit }
  const body = { innerText: '' }
  const { query } = fixture('/school-search-ssr', { body, querySelector: () => root })
  assert.equal(query('filled', '654321').kind, 'waitingForSubmit')
  assert.equal(taps, 0)
  assert.equal(query('filled', '123456').kind, 'submitted')
  query('filled', '123456')
  assert.equal(taps, 1)
  body.innerText = '这是您的包裹吗'
  assert.equal(query('submitted', '123456').kind, 'verify')
  assert.equal(taps, 1)
})

test('a changed card cannot masquerade as an empty list', () => {
  const tab = { ...visible, innerText: '待取件', className: 'tabItem--mock tabItemActive--mock' }
  const changed = { ...visible, dataset: { role: 'package-item' }, querySelector: () => null }
  const { query } = fixture('/home', {
    querySelectorAll: sel => sel.includes('tabItem') ? [tab] : sel.includes('package-item') ? [changed] :
      sel.includes('empty') ? [{ ...visible, innerText: '暂无待取包裹', querySelector: () => null }] : [],
  })
  assert.equal(query().kind, 'unsupported')
})

test('submission is not itself a success, and confirmation takes priority over the result', () => {
  const body = { innerText: '' }
  let card = null
  const root = { querySelector: () => card }
  const { query } = fixture('/school-search-ssr', { body, querySelector: () => root })
  const read = () => query('submitted', 'SF123456')
  assert.equal(read(), null)
  body.innerText = '未查询到该包裹'
  assert.equal(read().kind, 'notFound')
  body.innerText = '确认信息后展示取件码'
  card = { ...visible, querySelector: sel => sel.includes('package-title--') ? { innerText: '取件码 A-12' } : null }
  assert.equal(read().kind, 'verify')
  body.innerText = ''
  assert.equal(read().title, '取件码 A-12')
})

test('only the two recognized search documents accept input', () => {
  const events = []
  const input = { ...visible, dispatchEvent(event) { events.push([event.type, this.value]) } }
  const root = { querySelector: () => input }
  const path = '/school-search-ssr'
  const location = { origin, pathname: path }
  const window = {}
  const query = runInNewContext(script, {
    window, top: window, location, Event,
    document: { querySelectorAll: () => [], querySelector: () => root },
    HTMLInputElement: { prototype: { set value(number) { this.value = number } } },
    getComputedStyle: () => ({ visibility: 'visible' }),
  })
  const fill = number => query(path, number, 'start')
  assert.equal(fill('SF 123456'), null)
  assert.equal(fill('SF123456').kind, 'filled')
  location.pathname = '/school-search'
  assert.equal(fill('SF654321').kind, 'filled')
  location.pathname = '/login'
  assert.equal(fill('SF987654'), null)
  assert.deepEqual(events, [['input', 'SF123456'], ['input', 'SF654321']])
})

test('only explicit visible no-pickup titles count as zero and no phone text is exported', () => {
  const tab = { ...visible, innerText: '待取件', className: 'tabItem--mock tabItemActive--mock' }
  const title = { ...visible, innerText: '未查到 000****0000 的包裹' }
  const panel = { ...visible, querySelector: sel => sel.includes('title--') ? title : null }
  const { query } = fixture('/home', {
    querySelectorAll: sel => sel.includes('tabItem') ? [tab] :
      sel.includes('empty--') ? [{ getClientRects: () => [] }, panel] : [],
  })
  for (const label of ['未查到 000****0000 的包裹', '您的 2 个手机号 都未查到包裹', '暂无待取包裹']) {
    title.innerText = label
    assert.deepEqual(JSON.parse(JSON.stringify(query())), { kind: 'parcels', rows: [] })
  }
  for (const label of ['加载中', '暂无追踪中包裹', '暂无已退回包裹', '查询错误', '未查到其他驿站的包裹']) {
    title.innerText = label
    assert.equal(query(), null)
  }
  title.innerText = '暂无待取包裹'
  tab.innerText = '待取件 1'
  assert.equal(query(), null)
  tab.innerText = '待取件'
  panel.getClientRects = () => []
  assert.equal(query(), null)
})

test('current station cards use only the main and bottom lines, even with a stale empty panel', () => {
  const tab = { ...visible, innerText: '待取件', className: 'tabItem--mock tabItemActive--mock' }
  const item = { ...visible, id: 'package-private', dataset: {}, querySelector: sel => ({
    innerText: sel.includes('mainLine--') ? '取件码 A-01' : sel.includes('bottomLine--') ? '示例快递' : '私人信息',
  }) }
  const { query } = fixture('/home', {
    querySelectorAll: sel => sel.includes('tabItem') ? [tab] : sel.includes('id^="package-"') ? [item] :
      sel.includes('empty') ? [{ ...visible, innerText: '暂无待取包裹', querySelector: () => null }] : [],
  })
  assert.deepEqual(JSON.parse(JSON.stringify(query())), {
    kind: 'parcels', rows: [{ station: '', title: '取件码 A-01', detail: '示例快递' }],
  })
})

test('read the embedded pending page only after its origin and path match', () => {
  const tab = { ...visible, innerText: '待取件', className: 'tabItem--xyz tabItemActive--xyz' }
  const title = { ...visible, innerText: '您的 1 个手机号 都未查到包裹' }
  const frame = { contentDocument: null }
  const { query } = fixture('/home', { getElementById: id => id === 'pickup-pending' ? frame : null })
  assert.equal(query(), null)
  const location = { origin: 'https://example.org', pathname: '/home' }
  frame.contentDocument = {
    location, body: { innerText: title.innerText },
    querySelectorAll: sel => sel.includes('tabItem') ? [tab] :
      sel.includes('empty--') ? [{ ...visible, querySelector: () => title }] : [],
  }
  assert.equal(query(), null)
  Object.assign(location, { origin, pathname: '/other' })
  assert.equal(query(), null)
  location.pathname = '/home'
  assert.equal(query().rows.length, 0)
  frame.contentDocument.body.innerText = '请先登录淘宝'
  assert.equal(query().kind, 'login')
})

function pendingResponse(blocks, count = 0, active = true) {
  return { ret: ['SUCCESS::ok'], data: { data: { componentList: [
    { componentCode: 'tabInfo', data: [{ tabKey: 'PENDING_PICKUP', active, count }] },
    { componentCode: 'stationPkgGroup', data: { stationGroupList: [{ stationGroup: blocks }] } },
  ] } } }
}

test('a pending frame that navigated cross-origin reports login', () => {
  const frame = { contentDocument: null }
  const crossOrigin = fixture('/home', {
    getElementById: () => frame,
    documentElement: { dataset: { pickupFrame: 'cross-origin' } },
  })
  assert.equal(crossOrigin.query().kind, 'login')
  const sameOrigin = fixture('/home', {
    getElementById: () => frame,
    documentElement: { dataset: { pickupFrame: 'same-origin' } },
  })
  assert.equal(sameOrigin.query(), null)
})

async function lookup(response) {
  let calls = 0
  const client = { request: async options => {
    calls++
    assert.equal(options.api, 'mtop.cainiao.pickup.plus.queryMultiStaPackages4Xy')
    assert.equal(options.LoginRequest, false)
    return response
  } }
  const { query } = fixture('/home', { defaultView: { lib: { mtop: client } } })
  assert.equal(query(), null)
  assert.equal(calls, 0)
  assert.equal(query('lookup'), null)
  assert.equal(query('lookup'), null)
  await new Promise(resolve => setImmediate(resolve))
  const result = query('lookup')
  assert.equal(calls, 1)
  return JSON.parse(JSON.stringify(result))
}

test('stalled page queries once, accepts only explicit pending emptiness on success', async () => {
  const empty = [{ componentCode: 'noPackage' }]
  assert.deepEqual(await lookup(pendingResponse(empty)), { kind: 'parcels', rows: [] })
  assert.equal(await lookup(pendingResponse(empty, 1)), null)
  assert.equal(await lookup(pendingResponse([], 0)), null)
  assert.equal(await lookup(pendingResponse(empty, 0, false)), null)
  assert.equal(await lookup({ ...pendingResponse(empty), ret: ['FAIL::retry'] }), null)
  assert.equal(await lookup({ ret: ['SUCCESS'], data: {} }), null)
})

test('station response includes only display lines for pending packages', async () => {
  const item = { firstLine: [{ text: '取件码' }, { text: 'A-22' }], secondLine: [{ text: 'private' }],
    thirdLine: [{ text: '示例快递' }], pickupCode: 'private', waybillNo: 'private' }
  const result = await lookup(pendingResponse([
    { componentCode: 'packageTitle', data: { stationName: '东门' } },
    { componentCode: 'groupList', data: { groupList: [{ packageList: [item] }] } },
    { componentCode: 'packageList', data: { packageList: [item] } },
  ], 2))
  const card = { station: '东门', title: '取件码 A-22', detail: '示例快递' }
  assert.deepEqual(result, { kind: 'parcels', rows: [card, card] })
})

test('do not cache a partially rendered list as the exact pending count', async () => {
  const row = { firstLine: [{ text: '虚构包裹' }] }
  const group = n => [{ componentCode: 'packageList', data: { packageList: Array(n).fill(row) } }]
  assert.equal(await lookup(pendingResponse(group(1), 3)), null)
  assert.equal(await lookup(pendingResponse(group(1), 0)), null)
  assert.equal((await lookup(pendingResponse(group(1), '1'))).rows.length, 1)
  const capped = await lookup(pendingResponse(group(100), 103))
  assert.equal(capped.limited, true)
  assert.equal(capped.rows.length, 100)
})
