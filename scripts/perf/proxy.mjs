// 요청을 앱 두 대로 나누는 프록시. perf.sh up 2 가 띄운다. 따로 실행: node proxy.mjs [선택]
//   --listen 8081   --a 8082   --b 8083
//   --default rr|a|b            규칙에 걸리지 않은 요청. rr은 번갈아 보낸다(기본)
//   --rule 정규식=a|b           경로가 맞으면 그 서버로 고정. 여러 번 줄 수 있고 먼저 준 것이 이긴다
// 요청에 x-perf-server: a|b 머리말이 있으면 규칙보다 먼저다. 응답에 같은 이름의 머리말로 처리한 서버를 적는다.
// 바깥 주소가 http://localhost:8081 그대로이도록 Host, Origin, Cookie를 바꾸지 않고 넘긴다.
// 만드는 것: 표준 출력의 요청 기록(서버, 메서드, 경로, 상태). 질의 값에는 로그인 코드가 있어 적지 않는다. 지우는 것: 없음.
import { Agent, createServer, request } from 'node:http'
import { parseArgs } from 'node:util'

const { values } = parseArgs({
  options: {
    listen: { type: 'string', default: '8081' },
    a: { type: 'string', default: '8082' },
    b: { type: 'string', default: '8083' },
    default: { type: 'string', default: 'rr' },
    rule: { type: 'string', multiple: true, default: [] },
  },
})
if (!['rr', 'a', 'b'].includes(values.default)) throw new Error('--default는 rr, a, b 가운데 하나입니다')
const rules = values.rule.map((rule) => {
  const [, pattern, server] = /^(.+)=(a|b)$/.exec(rule) ?? []
  if (!server) throw new Error(`--rule 형식이 틀렸습니다: ${rule}`)
  return { pattern: new RegExp(pattern), server }
})
const agent = new Agent({ keepAlive: true, maxSockets: Infinity })
let turn = 0

function choose(path, forced) {
  if (forced === 'a' || forced === 'b') return forced
  const rule = rules.find(({ pattern }) => pattern.test(path))
  if (rule) return rule.server
  return values.default === 'rr' ? 'ab'[turn++ % 2] : values.default
}

createServer((incoming, outgoing) => {
  const path = incoming.url.split('?')[0]
  const { 'x-perf-server': forced, ...headers } = incoming.headers
  const server = choose(path, forced)
  const upstream = request(
    { host: '127.0.0.1', port: values[server], method: incoming.method, path: incoming.url, headers, agent },
    (response) => {
      console.log(server, incoming.method, path, response.statusCode)
      // rawHeaders는 여러 줄인 Set-Cookie를 합치지 않는다
      outgoing.writeHead(response.statusCode, [...response.rawHeaders, 'x-perf-server', server])
      response.on('error', () => outgoing.destroy())
      response.pipe(outgoing)
    },
  )
  upstream.on('error', (error) => {
    console.log(server, incoming.method, path, error.code)
    if (outgoing.headersSent) outgoing.destroy()
    else outgoing.writeHead(502, { 'x-perf-server': server }).end()
  })
  outgoing.on('close', () => outgoing.writableFinished || upstream.destroy())
  incoming.pipe(upstream)
}).listen(Number(values.listen), '127.0.0.1')
