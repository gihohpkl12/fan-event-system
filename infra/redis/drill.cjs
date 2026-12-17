// Dedicated disposable Compose project only. Never point this at a shared deployment.
const {execFileSync, spawn} = require('node:child_process')
const assert = require('node:assert/strict')
const sleep = ms => new Promise(r => setTimeout(r, ms))
const docker = (...args) => execFileSync('docker', args, {encoding:'utf8'}).trim()
const prefix = 'fan-proof-516a-'
const redis = (...args) => docker('exec',prefix+'redis-replica-1','redis-cli','--raw',...args)
async function post(path, body) {
  const r = await fetch('http://127.0.0.1:18561/events'+path, {
    method:'POST',headers:{'content-type':'application/json'},body:JSON.stringify(body),
    signal:AbortSignal.timeout(8000)})
  return {status:r.status, body:await r.json()}
}
async function main() {
  assert.match(docker('port',prefix+'nginx-1','8080'), /:18561\b/)
  assert.match(redis('info','replication'),/master_link_status:up/)
  const now = Date.now()
  const created = await post('', {name:'drill',capacity:10000,startsAt:new Date(now-5000),endsAt:new Date(now+600000)})
  console.log(created)
  assert.equal(created.status,201)
  const eventId = created.body.eventId
  const apply = userId => post('/applications',{eventId,userId,requestedAt:Date.now(),requestId:crypto.randomUUID()})
  const batch = n => Promise.all(Array.from({length:32},(_,i)=>apply(n+i)))
  const won = r => r.status===200 && r.body.success===true
  const before = await batch(1)
  console.log('before',before.filter(won).length,before[0])
  assert(before.every(won))
  assert.doesNotMatch(docker("exec",prefix+"redis-primary-1","redis-cli","info","commandstats"),/cmdstat_waitaof:/)
  const start = Date.now()
  const during = batch(33)
  const kill = spawn('docker',['kill',prefix+'redis-primary-1'],{stdio:'inherit'})
  const killed = new Promise(resolve=>kill.on('exit',resolve))
  const results = await during
  assert.equal(await killed,0)
  const confirmed = results.filter(won).map(r=>r.body.userId)
  console.log('in flight winners',confirmed.length)
  for(let i=0; Date.now()-start<150000; i++){
    await sleep(1000)
    const r = await apply(100+i)
    console.log(Date.now()-start,r.status,r.body.code || r.body.success)
    if(won(r)){
      assert.match(redis('info','replication'),/role:master/)
      assert.match(redis('info','replication'),/connected_slaves:1/)
      const after = await batch(1000)
      assert(after.every(won))
      for (const id of [1,...confirmed]) assert(won(await apply(id)))
      if(process.env.DRILL_FILL!=="0"){
        for(let n=2000;n<12200;n+=32){
          const page=await batch(n)
          assert(page.every(r=>r.status===200))
          if(page.every(r=>!won(r))) break
        }
        assert(won(await apply(1)))
        assert.equal((await apply(20000)).body.success,false)
      }
      assert.doesNotMatch(redis("info","commandstats"),/cmdstat_waitaof:/)
      const key = 'event:{'+eventId+'}:'
      for(let j=0;j<40;j++){
        const n = Number(redis('hlen',key+'winners'))
        const db = Number(docker('exec',prefix+'postgres-1','psql','-U','fan_event','-Atc','SELECT count(*) FROM event_winner WHERE event_id='+eventId))
        if(n===db && n===Number(redis('hget',key+'settings','acked'))){
          assert.equal(n+Number(redis('get',key+'remaining')),10000)
          if(process.env.DRILL_FILL!=="0") assert.equal(n,10000)
          console.log('PASS', {eventId,n,db})
          return
        }
        await sleep(1000)
      }
      throw Error('consumer did not drain')
    }
    assert.equal(r.status,503)
    assert.equal(r.body.success,undefined)
  }
  throw Error('no recovery')
}
main().catch(e=>{console.error(e); process.exitCode=1})
