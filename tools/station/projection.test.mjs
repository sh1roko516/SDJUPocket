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
  const document = { body: { innerText: '' }, querySelectorAll: () => [], querySelector: () => null, ...overrides }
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
  const tab = { ...visible, innerText: '待取件 1', className: 'tabItem--mock', click() { taps++ } }
  const rows = []
  const { query } = fixture('/home', {
    querySelectorAll: sel => sel.includes('tabItem') ? [tab] : sel.includes('package-item') ? rows : [],
    querySelector: sel => sel.includes('empty') ? empty : null,
  })
  assert.equal(query().kind, 'selecting')
  assert.equal(query('selecting'), null)
  assert.equal(taps, 1)
  tab.className += ' tabItemActive--mock'
  assert.equal(query('selecting'), null)
  empty = { ...visible, innerText: '暂无待取包裹' }
  assert.equal(query().rows.length, 0)
  rows.push({ ...visible, dataset: { role: 'station' }, querySelector: () => ({ innerText: '东门示例站' }) })
  rows.push({ ...visible, dataset: { role: 'package-item' }, querySelector: sel =>
    sel.includes('title--') ? { innerText: 'A-123' } : sel.includes('desc--') ? { innerText: '示例快递' } : null })
  assert.deepEqual({ ...query().rows[0] }, { station: '东门示例站', title: 'A-123', detail: '示例快递' })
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
  assert.equal(query('filled', '654321'), null)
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
    querySelectorAll: sel => sel.includes('tabItem') ? [tab] : sel.includes('package-item') ? [changed] : [],
    querySelector: () => ({ ...visible, innerText: '暂无待取包裹' }),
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
