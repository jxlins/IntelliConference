// Only started from BrowserLifecycleMysqlIT with its own random-port backend and test inbox.
import {createServer,request} from 'node:http'
import {readFileSync,mkdtempSync,rmSync} from 'node:fs'
import {join} from 'node:path'
import {execFile} from 'node:child_process'
import {promisify} from 'node:util'
import {randomUUID} from 'node:crypto'
const port=Number(process.argv[2]), dir=process.argv[3]
if (!Number.isInteger(port) || !dir) throw Error('Run BrowserLifecycleMysqlIT')
const profile=mkdtempSync(join(dir,'chrome-'))
const secret=randomUUID()
const index=readFileSync('dist/index.html')
let pending
const server=createServer((req,res)=>{
  const path=new URL(req.url,'http://localhost').pathname
  if (req.headers.host!=='127.0.0.1:'+server.address().port) {res.writeHead(400);return res.end()}
  if (path.startsWith('/api/')) {
    const upstream=request({host:'127.0.0.1',port,path:req.url,method:req.method,
      headers:{...req.headers,host:'127.0.0.1:'+port}},response=>{
      res.writeHead(response.statusCode,response.headers)
      response.pipe(res)
    })
    upstream.on('error',()=>{res.writeHead(502);res.end()})
    return req.pipe(upstream)
  }
  if (path==='/pending') {pending=res;return}
  if (path==='/finish') {pending?.end();return res.end()}
  if (path.startsWith('/invite-') && /^\/invite-\d+$/.test(path) && req.headers['x-inbox']===secret)
    return res.end(readFileSync(join(dir,path.slice(1))))
  if (/^\/assets\/[\w.-]+\.(js|css)$/.test(path)) {
    res.setHeader('Content-Type',path.endsWith('.js')?'text/javascript':'text/css')
    return res.end(readFileSync('dist'+path))
  }
  res.setHeader('Content-Type','text/html;charset=utf-8')
  if (path==='/'+secret) return res.end('<!DOCTYPE html><body><img hidden src="/pending"><script type="module">'+readFileSync('tests/liveJourney.mjs','utf8')+'</script></body>')
  res.end(index)
})
server.listen(0,'127.0.0.1')
await new Promise(resolve=>server.once('listening',resolve))
try {
  const {stdout}=await promisify(execFile)(process.env.CHROME || 'chrome',['--headless','--no-first-run',
    '--disable-background-networking','--user-data-dir='+profile,'--dump-dom','http://127.0.0.1:'+server.address().port+'/'+secret],
    {windowsHide:true,timeout:180000})
  const result=stdout.match(/<body>(L10 [^<]*)<\/body>/)?.[1]
  if (!result?.startsWith('L10 PASS')) throw Error(result || 'no browser result')
  console.log(result)
} finally {
  server.close()
  rmSync(profile,{recursive:true,force:true,maxRetries:5})
}
