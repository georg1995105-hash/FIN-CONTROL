// Real public-page browser evidence, no customer login, checkout or provider call.
// Run only on the existing disposable hosted runner, with Chrome's normal sandbox.
'use strict';
const fs=require('node:fs/promises');
const path=require('node:path');
const {spawnSync}=require('node:child_process');
const {createHash}=require('node:crypto');
const assert=require('node:assert/strict');
const ORIGIN='https://go.veor.pro';
function requestPolicy(method,value) {
  if(!['GET','HEAD'].includes(method))return 'write_method';
  let url;try{url=new URL(value);}catch{return 'invalid_url';}
  if(url.origin!==ORIGIN||url.username||url.password)return 'other_origin';
  if(url.pathname.startsWith('/guest/api/')&&!['/guest/api/bootstrap','/guest/api/ip'].includes(url.pathname))return 'private_api';
  return null;
}
function selfTest() {
  assert.equal(requestPolicy('GET',ORIGIN+'/guest/api/bootstrap'),null);
  assert.equal(requestPolicy('GET',ORIGIN+'/app.js?v=version'),null);
  for(const method of ['POST','PUT','PATCH','DELETE','OPTIONS'])assert.equal(requestPolicy(method,ORIGIN+'/guest/api/intents'),'write_method');
  for(const url of ['http://go.veor.pro/','https://go.veor.pro.evil.test/','https://go.veor.pro@evil.test/','http://127.0.0.1/','file:///etc/passwd'])assert.ok(requestPolicy('GET',url));
  assert.equal(requestPolicy('GET',ORIGIN+'/guest/api/access/opaque-customer-id'),'private_api');
  assert.equal(requestPolicy('GET',ORIGIN+'/guest/api/intents/opaque-order'),'private_api');
  console.log('READ_ONLY_REQUEST_BOUNDARY_PASS');
}
if(process.argv.includes('--self-test')){selfTest();return;}

async function main() {
  assert.equal(process.env.GITHUB_ACTIONS,'true','Use the existing hosted browser runner');
  assert.equal(process.env.RUNNER_ENVIRONMENT,'github-hosted','A disposable hosted runner is required');
  assert.notEqual(process.getuid(),0,'Chrome must run as the normal unprivileged runner');
  const sdk=process.env.PC_BROWSER_SDK;assert.ok(sdk,'Verified temporary browser SDK is required');
  assert.equal(require(path.join(sdk,'package.json')).version,'1.65.1');
  const {chromium}=require(sdk);
  const out=path.resolve('store-browser-evidence');await fs.mkdir(out,{mode:0o700});
  let browser;
  const proof={scope:'current-public-store-readonly-browser',qa_source_sha:process.env.GITHUB_SHA,
    origin:ORIGIN,passed:false,cases:[],static_sha256:{},blocked:[],http_errors:[],uncaught:[],
    customer_login:false,payment_created:false,subscription_modified:false,
    sandbox_payment_acceptance:false,telegram_miniapp_acceptance:false,physical_device_acceptance:false,
    service_workers:'blocked for complete request interception; no PWA acceptance',sdk_version:'1.65.1'};
  try {
    const chrome=['google-chrome','google-chrome-stable','chromium','chromium-browser'].map(name=>spawnSync('which',[name],{encoding:'utf8'})).find(result=>result.status===0)?.stdout.trim();
    assert.ok(chrome,'Preinstalled Chrome is unavailable; do not weaken the OS or install a paid browser');
    browser=await chromium.launch({executablePath:chrome,headless:true,chromiumSandbox:true,args:['--enable-automation']});
    proof.browser_version=browser.version();
    const command=await browser.newBrowserCDPSession();
    const {arguments:flags}=await command.send('Browser.getBrowserCommandLine');
    assert.ok(!flags.some(flag=>['--no-sandbox','--disable-setuid-sandbox','--disable-web-security'].includes(flag)),'Unsafe browser launch flag');
    proof.chromium_sandbox_enabled=true;await command.detach();
    for(const [width,theme] of [[320,'graphite'],[390,'light'],[768,'graphite'],[1280,'light']]) {
      const context=await browser.newContext({viewport:{width,height:900},deviceScaleFactor:1,
        isMobile:width<500,hasTouch:width<500,serviceWorkers:'block',acceptDownloads:false,ignoreHTTPSErrors:false});
      const assets=[];
      await context.route('**/*',async route=>{
        const request=route.request();const denied=requestPolicy(request.method(),request.url());
        if(denied){proof.blocked.push({method:request.method(),reason:denied});await route.abort('blockedbyclient');}
        else await route.continue();
      });
      const page=await context.newPage();
      page.on('pageerror',()=>proof.uncaught.push('Uncaught public-page script error'));
      page.on('response',response=>{
        const url=new URL(response.url());
        if(url.origin!==ORIGIN)return;
        if(response.status()>=400)proof.http_errors.push({path:url.pathname,status:response.status()});
        if(url.pathname==='/'||/\.(?:css|js)$/.test(url.pathname))assets.push({name:url.pathname,response});
      });
      try {
        const navigation=await page.goto(ORIGIN+'/',{waitUntil:'networkidle',timeout:45000});
        assert.equal(navigation.status(),200);await page.waitForFunction(()=>document.querySelectorAll('#plan-cards .plan-card').length===2);
        await page.evaluate(()=>document.fonts.ready);
        await page.locator('button[aria-label^="Тема оформления"]').click();
        await page.locator(`[data-theme-option="${theme}"]`).click();
        assert.equal(await page.locator(`[data-theme-option="${theme}"]`).getAttribute('aria-checked'),'true');
        const viewport=await page.evaluate(()=>({width:innerWidth,scrollWidth:document.documentElement.scrollWidth,
          background:getComputedStyle(document.body).backgroundColor,title:document.title,
          plans:[...document.querySelectorAll('#plan-cards .plan-card')].map(e=>({title:e.querySelector('h3').textContent.trim(),price:e.querySelector('.plan-price').textContent.trim()}))}));
        assert.ok(viewport.scrollWidth<=viewport.width+1,'Public page overflows horizontally at '+width);
        assert.match(viewport.title,/PHANTOM/i);assert.equal(viewport.plans.length,2);
        await page.screenshot({path:path.join(out,`${width}-${theme}-home.png`)});
        await page.locator('a[href="#plans"]').filter({hasText:'Купить VPN'}).click();
        await page.locator('#periods [data-days="90"]').click();
        assert.equal(await page.locator('#periods [data-days="90"]').getAttribute('aria-pressed'),'true');
        const plans=await page.locator('#plan-cards .plan-card').evaluateAll(entries=>entries.map(e=>({title:e.querySelector('h3').textContent.trim(),price:e.querySelector('.plan-price').textContent.trim()})));
        assert.deepEqual(plans.map(p=>p.title),viewport.plans.map(p=>p.title));
        assert.ok(plans.every((p,i)=>p.price!==viewport.plans[i].price),'Period selection did not update native public pricing');
        await page.locator('#plans').screenshot({path:path.join(out,`${width}-${theme}-plans.png`),animations:'disabled'});
        for(const {name,response} of assets){
          const bytes=await response.body();const digest=createHash('sha256').update(bytes).digest('hex');
          if(proof.static_sha256[name])assert.equal(proof.static_sha256[name],digest,'Public assets changed during browser observation');
          proof.static_sha256[name]=digest;
        }
        proof.cases.push({width,theme,...viewport,selected_days:90,selected_plans:plans});
      } catch(error) {
        await page.screenshot({path:path.join(out,`${width}-${theme}-failure.png`)}).catch(()=>{});
        throw error;
      } finally {await context.close();}
    }
    assert.equal(proof.blocked.length,0,'Unexpected request was safely blocked; inspect the public flow');
    assert.equal(proof.uncaught.length,0,'Public storefront raised an uncaught script error');
    assert.equal(proof.http_errors.length,0,'Public storefront resource failed');
    assert.ok(proof.static_sha256['/']&&proof.static_sha256['/app.js']&&proof.static_sha256['/style.css']);
    proof.passed=true;console.log('PUBLIC_STOREFRONT_READ_ONLY_BROWSER_PASS');
  } catch(error) {proof.failure=error.message;throw error;}
  finally {
    if(browser)await browser.close();
    proof.temporary_browser_contexts_closed=true;
    await fs.writeFile(path.join(out,'proof.json'),JSON.stringify(proof,null,2)+'\n',{mode:0o600});
  }
}
main().catch(error=>{console.error(error.message);process.exitCode=1;});
