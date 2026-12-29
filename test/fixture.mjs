// Run with bun test/fixture.mjs. Loopback only, no T3 service or model credentials.
import assert from 'node:assert/strict';
const project = {id:'local',title:'T3 Pocket',defaultModelSelection:{instanceId:'test',model:'offline'}};
const projects=[project,{...project,id:'web',title:'Demo Web'},{...project,id:'cli',title:'CLI Tools'}];
const ago=minutes=>new Date(Date.now()-minutes*60000).toISOString();
const thread = {id:'demo',projectId:project.id,title:'bb10-t3-pocket v0.1.0 release',modelSelection:project.defaultModelSelection,status:'completed',updatedAt:ago(0)};
const finished={...thread,id:'done',title:'Initial project scaffolding',settledOverride:'settled',settledAt:ago(300),updatedAt:ago(300)};
const threads = [thread, finished,
  {...thread,projectId:'web',id:'mobile',title:'Add keyboard shortcuts guide',status:'idle',updatedAt:ago(9)},
  {...thread,projectId:'cli',id:'voice',title:'Refactor HTTP gzip parser',status:'idle',updatedAt:ago(60)},
  {...thread,projectId:'cli',id:'active',title:'Build native Markdown renderer',status:'running',updatedAt:ago(3)}
];
const before=ago(600);
const earlier=Array.from({length:32},(_,i)=>{
  const at = ago(1440*(i+1));
  return {...finished,projectId:projects[(i+2)%3].id,id:'old-'+i,title:['Setup unit test runner','Add TLS 1.2 socket factory','Verify API 18 packaging'][i] || 'Sample thread #'+(i+1),settledAt:at,updatedAt:at};
});
const timelines = new Map([[thread.id, [
  {id:'first',threadId:thread.id,role:'user',text:'检查一下 `bb10-t3-pocket` 的发布前清单。'},
  {id:'second',threadId:thread.id,role:'assistant',text:[
    '## v0.1.0 发布检查完成',
    '',
    '已完成 **gzip 增量同步** 与原生 *Markdown* 渲染，关键指标如下：',
    '',
    '| 项目 | 状态 |',
    '| --- | --- |',
    '| 公网同步 | **已修复** (~63 KB) |',
    '| 中英文切换 | **支持** (`zh` / `en`) |',
    '| Markdown | **支持** (API 18) |',
    '',
    '- [x] `GET /bounded` 流式解析',
    '- [x] `afterSequence` 增量接续',
    '- [x] 实体键盘与光学触控板导航',
    '',
    '> 覆盖安装保留已有配对令牌，无需重新扫码。',
    '',
    '```bash',
    './test/check.sh && ./build.sh',
    '```'
  ].join('\n')}
]]]);
for (const item of [...threads.slice(1), ...earlier]) {
  timelines.set(item.id,[{id:item.id+'-msg',threadId:item.id,role:'assistant',text:'已保存测试结果。'}]);
}
const json = Response.json.bind(Response);
// Optional first-open failures for testing recovery on an otherwise healthy socket.
const stallOnce = process.env.T3_TEST_STALL === '1';
let stalled = false;
const server = Bun.serve({
  hostname:'127.0.0.1', port:46984,
  async fetch(req, server) {
    const url = new URL(req.url);
    switch (url.pathname) {
      case '/.well-known/t3/environment':
        return json({environmentId:'offline',orchestrationProtocolVersion:2});
      case '/oauth/token': {
        const form = new URLSearchParams(await req.text());
        if (form.get('subject_token')!=='demo') return json({}, {status:401});
        return json({token_type:'Bearer',access_token:'test-only'});
      }
      case '/api/auth/websocket-ticket/rpc':
        assert.equal(req.headers.get('authorization'), 'Bearer test-only');
        return json({ticket:'one-use'});
      case '/ws':
        assert.equal(url.searchParams.get('wsTicket'),'one-use');
        assert.equal(url.searchParams.get('orchestrationProtocol'),'2');
        if (server.upgrade(req,{data:{}})) return;
    }
    const bounded = url.pathname.match(/^\/api\/orchestration\/threads\/([^/]+)\/bounded$/);
    if (bounded) {
      assert.equal(req.headers.get('authorization'), 'Bearer test-only');
      assert.equal(req.headers.get('x-t3-orchestration-protocol'), '2');
      const tid = decodeURIComponent(bounded[1]);
      if (stallOnce && !stalled) return json({}, {status:404});
      if (tid === 'voice') return json({}, {status:404});
      const row = [...threads, ...earlier].find(t => t.id === tid);
      if (!row) return json({}, {status:404});
      const payload = JSON.stringify({
        eventLogId: 'fixture-log',
        snapshotSequence: 100,
        hasMoreHistory: false,
        projection: {
          thread: row,
          messages: timelines.get(tid) || [],
          visibleTurnItems: [{ type: 'tool', output: 'x'.repeat(200000) }]
        }
      });
      if ((req.headers.get('accept-encoding') || '').includes('gzip')) {
        return new Response(Bun.gzipSync(Buffer.from(payload)), {
          headers: { 'content-type': 'application/json', 'content-encoding': 'gzip' }
        });
      }
      return new Response(payload, { headers: { 'content-type': 'application/json' } });
    }
    return json({}, {status:404});
  },
  websocket:{
    message(ws,raw) {
      const {id, tag, payload:p, _tag, requestId} = JSON.parse(raw);
      if (_tag==='Interrupt' && requestId===ws.data.stream) ws.data.stream=null;
      if (_tag!=='Request') return;
      const send = obj=>ws.send(JSON.stringify(obj));
      const chunk = (req, value)=>send({_tag:'Chunk',requestId:req,values:[value]});
      const ok = value=>send({_tag:'Exit',requestId:id,exit:{_tag:'Success',value}});
      console.log(tag,p.type||'');
      const projectThread = () => [...threads,...earlier].find(t=>t.id===p.threadId);
      const projection = () => ({thread:projectThread(),messages:timelines.get(p.threadId)});
      switch (tag) {
        case 'orchestration.subscribeShell':
          const olderSettled={before,counts:projects.map(({id})=>({projectId:id,count:earlier.filter(t=>t.projectId===id).length}))};
          chunk(id,{kind:'snapshot',snapshot:{projects,threads,olderSettled}});
          chunk(id,{kind:'snapshot',resolvedRepositoryIdentityRoots:[],snapshot:{projects,threads:[]}});
          return;
        case 'orchestration.getOlderSettledThreads':
          assert.ok(p.projectIds.length && p.projectIds.every(id=>projects.some(project=>project.id===id)));
          assert.ok(p.limit > 0 && p.limit <= 50);
          const start=p.before.threadId ? earlier.findIndex(t=>t.id===p.before.threadId)+1 : 0;
          assert.equal(p.before.settledAt, start ? earlier[start-1].settledAt : before);
          ok({snapshotSequence:1,threads:earlier.slice(start).filter(t=>p.projectIds.includes(t.projectId)).slice(0,p.limit),counts:[]});
          return;
        case 'orchestration.getThreadProjection':
          assert.deepEqual(p.fields,['messages']);
          if (stallOnce && !stalled) return;
          if (p.threadId==='mobile') {
            // Even a response sent after switching threads must not change the current chat.
            setTimeout(()=>{ if (ws.readyState===1) ok(projection()); },1200);
          } else if (p.threadId==='voice') {
            send({_tag:'Exit',requestId:id,exit:{_tag:'Failure',cause:[]}});
          } else ok(projection());
          return;
        case 'orchestration.subscribeThread':
          if (stallOnce && !stalled) { stalled=true; return; }
          ws.data.stream=id;
          ws.data.thread=p.threadId;
          if (p.afterSequence === 100 && p.eventLogId === 'fixture-log') {
            chunk(id, { kind: 'synchronized' });
          } else {
            chunk(id,{kind:'snapshot',snapshotSequence:100,eventLogId:'fixture-log',projection:{...projection(),
              turnItems:[{type:'tool',output:'x'.repeat(600000)}]}});
            if (p.requestCompletionMarker) chunk(id, { kind: 'synchronized' });
          }
          return;
        case 'orchestration.launchThread':
          assert.ok(projects.some(project=>p.projectId===project.id));
          assert.equal(p.runtimeMode, 'approval-required');
          assert.equal(p.workspaceStrategy.type, 'root');
          assert.deepEqual(p.modelSelection,project.defaultModelSelection);
          threads.unshift({...thread,projectId:p.projectId,id:p.threadId,title:p.title});
          timelines.set(p.threadId,[]);
          break;
        case 'orchestration.dispatchCommand':
          assert.equal(p.type,'message.dispatch');
          assert.equal(p.dispatchMode.type,'start_immediately');
          assert.equal(p.createdBy,'user');
          assert.equal(p.threadId,ws.data.thread);
          break;
        default: throw Error(tag);
      }
      const row=projectThread(), items=timelines.get(row.id), input=p.initialMessage||p;
      assert.ok(input.text && input.messageId && p.commandId);
      assert.equal(p.creationSource,'mobile');
      const user={id:input.messageId,threadId:row.id,text:input.text,role:'user'};
      const answer={id:crypto.randomUUID(),threadId:row.id,role:'assistant'};
      const notify=message=>{
        if(ws.data.stream && ws.data.thread===row.id)
          chunk(ws.data.stream,{kind:'event',event:{type:'message.updated',payload:message}});
      };
      const update=()=>chunk('1',{kind:'thread.updated',location:'active',thread:row});
      row.status='running';
      items.push(user);
      ok(p.initialMessage?{threadId:row.id,projection:projection()}:{sequence:2});
      update();
      notify(user);
      setTimeout(()=>{
        items.push(answer);
        Object.assign(answer,{text:'已收到',streaming:true});
        notify(answer);
      },500);
      setTimeout(()=>{
        Object.assign(answer,{text:'已收到 “'+input.text+'”。这是本地测试回复。',streaming:false});
        row.status='completed';
        notify(answer);
        update();
      },1800);
    }
  }
});
console.log('Emulator address 10.0.2.2:'+server.port+' / code demo');
