// Run from android/ with Playwright installed, CHROME_PATH optional. No real network.
const {chromium}=require('playwright'), fs=require('node:fs'), assert=require('node:assert');
(async()=>{
 const browser=await chromium.launch({executablePath:process.env.CHROME_PATH,headless:true});
 try{
 const p=await browser.newPage({viewport:{width:393,height:874},hasTouch:true,isMobile:true});
 p.setDefaultTimeout(4000);
 const errors=[];p.on('pageerror',e=>errors.push(String(e)));
 p.on('dialog',d=>d.accept());
 await p.route('**/*',r=>{
   const url=new URL(r.request().url());
   if(url.origin!=='https://office.invalid')return r.abort();
   if(url.pathname==='/')return r.fulfill({contentType:'text/html; charset=utf-8',body:fs.readFileSync('assets/office.html')});
   return r.fulfill({contentType:'image/png',body:fs.readFileSync('assets/avatars/grok.png')});
 });
 await p.addInitScript(()=>{
   const key='office-app-v1-state';
   if(!localStorage.getItem(key))localStorage.setItem(key,JSON.stringify({
    version:1,hostId:'gemini',activeTopicId:'one',seats:[{id:'grok',vision:'yes'}],serious:false,
    topics:[{id:'one',name:'旧话题',draft:'原草稿',messages:[{text:'最初问题'},{seatId:'grok',role:'discuss',text:'指定原话'},{seatId:'claude',role:'discuss',text:'未特邀'},{seatId:'gemini',role:'summary',text:'总结'}]}]
   }));
   window.calls=[];window.OfficeBridge={postMessage(raw){
     const q=JSON.parse(raw);let result={};
     if(q.action==='load')result={model:'model',key:'•••• 0000',url:''};
     if(q.action==='getVersion')result={version:'1.4.1',versionCode:9};
     if(q.action==='pickPhoto')result={id:'11111111-1111-4111-8111-111111111111',label:'[图片：截图，5×6，约1 KB]',w:5,h:6};
     if(q.action==='send'){
       window.calls.push(q);
       result=window.fail?{error:'测试错误'}:{role:q.stage,text:q.stage==='follow'?'仅席可见'+ '测'.repeat(180):'常规发言'};
     }
     setTimeout(()=>window.__officeNativeReceive({seq:q.seq,result}),q.action==='send'?(window.slow&&q.stage==='host'?1900:160):0);
   }};
 });
 const el=s=>p.locator(s), read=()=>p.evaluate(()=>JSON.parse(localStorage.getItem('office-app-v1-state'))),
 calls=()=>p.evaluate(()=>window.calls),done=()=>p.waitForFunction(()=>document.querySelector('#sendBtn').dataset.state!=='busy');
 let count=0;function check(name,ok){assert.ok(ok,name);console.log('PASS',name);count++}
 const menu=async i=>{ await p.waitForTimeout(640);
  await el('[data-index="'+i+'"] .bubble').dispatchEvent('contextmenu');
  await el('.bubble-copy-menu').waitFor();
 };
 const ask=el('.bubble-copy-menu [data-action=ask]'), input=el('#messageInput'),send=el('#sendBtn');
 await p.goto('https://office.invalid/');await p.waitForTimeout(250);
 await menu(2);check('unavailable seat reason and settings',await ask.isDisabled()&&await el('[data-action=settings]').isVisible()&&(await el('.bubble-copy-menu small').innerText()).includes('特邀'));
 await el('[data-action=settings]').click();check('jump to card',await el('[data-seat-card=claude].strip-jump').isVisible());await el('#closeStatusBtn').click();
 await menu(1);await ask.click();check('draft retained',await input.inputValue()==='原草稿');
 await el('#cancelAsk').click();check('cancel keeps text',await input.inputValue()==='原草稿'&&await el('#askBar').isHidden());
 await menu(1);await ask.click();await input.fill('凯撒问什么？');
 await p.reload();await p.waitForTimeout(250);check('draft + seat restored',await input.inputValue()==='凯撒问什么？'&&(await el('#askTitle').innerText()).includes('Grok'));
 await el('#pickPhoto').click();await el('#photoDraft img').waitFor();await send.click();await done();
 const a=await calls(),s=await read(),t=s.topics[0];
 check('exactly one follow request',a.length===1&&a[0].stage==='follow'&&a[0].seatId==='grok');
 check('original context',a[0].message.text.includes('指定原话')&&a[0].message.text.includes('最初问题'));
 check('vision route',a[0].photoId&&a[0].vision==='yes');
 check('timeline + casual limit',t.messages.length===6&&t.messages[5].role==='follow'&&Array.from(t.messages[5].text).length===150&&await el('.ask-label').isVisible());
 check('notebook contains user only',s.notebook.some(n=>n.proposer==='凯撒'&&n.quote.includes('凯撒问什么？'))&&!JSON.stringify(s.notebook).includes('仅席可见'));
 check('host and lineup unchanged',s.hostId==='gemini'&&!s.seats.some(x=>x.guest)&&!t.run);
 await p.evaluate(()=>window.slow=true);await input.fill('继续');await send.click();await menu(1);
 check('busy disabled',await ask.isDisabled()&&(await el('.bubble-copy-menu small').innerText()).includes('进行中'));
 await done();
 const normal=(await calls()).slice(1);
 check('normal plan',normal.map(q=>q.stage).join(',')==='host,discuss,discuss,discuss,summary');
 check('reply absent from normal context',!JSON.stringify(normal).includes('仅席可见'));
 await p.reload();await p.waitForTimeout(220);
 await menu(5);await el('[data-action=quote]').click();
 check('manual quote',JSON.stringify((await read()).notebook).includes('仅席可见'));
 await input.fill('引用之后的普通问题');await send.click();await done();
 check('manual quote visible only after confirmation',(await calls()).every(q=>q.message.text.includes('仅席可见')));
 await p.evaluate(()=>window.calls=[]);
 await menu(5);await ask.click();await el('#seriousToggle').click();await input.fill('再问');await send.click();await done();
 const again=await calls();
 check('explicit follow chain',again.length===1&&again[0].message.text.includes('仅席可见')&&again[0].serious);
 check('serious not final',(await read()).topics[0].messages.at(-1).text.length>150&&!(await el('.msg-row').last().innerText()).includes('定版'));
 await p.evaluate(()=>window.fail=true);await menu(3);await ask.click();await input.fill('模拟失败');await send.click();await done();
 check('failure isolated',await el('[data-ask-again]').isVisible()&&await send.getAttribute('data-state')==='empty'&&(await calls()).length===2);
 await p.evaluate(()=>window.fail=false);
 await el('[data-ask-again]').click();await input.fill('重新追问');await send.click();await done();
 check('retry stays on target',(await calls()).length===3&&(await calls()).at(-1).seatId==='gemini'&&(await calls()).at(-1).stage==='follow');
 await p.evaluate(()=>{
   const key='office-app-v1-state',v=JSON.parse(localStorage.getItem(key)),t=v.topics[0];
   v.notebook=[];t.digest='';t.scanned=0;t.covered=0;
   t.messages=[{text:'原始背景'},{seatId:'grok',role:'follow',text:'独立秘密土壤剖面',follow:true},...Array.from({length:20},(_,i)=>({text:'普通旧话'+i}))];
   v.topics.push({id:'more',name:'土壤剖面',messages:[{seatId:'grok',role:'follow',text:'跨话题秘密土壤剖面',follow:true}]});
   localStorage.setItem('nextSeed',JSON.stringify(v));
 });
 await p.addInitScript(()=>{if(localStorage.nextSeed)localStorage.setItem('office-app-v1-state',localStorage.nextSeed)});
 await p.reload();await p.waitForTimeout(280);await input.fill('请说说土壤剖面');await send.click();await done();
 check('summary and cross topic exclusion',!JSON.stringify(await calls()).includes('秘密土壤剖面')&&!(await read()).topics[0].digest.includes('秘密土壤剖面'));
 check('no runtime errors',!errors.length);
 console.log('RESULT pass='+count+' fail=0');
 }finally{await browser.close()}
})().catch(e=>{console.error(e);process.exitCode=1});


