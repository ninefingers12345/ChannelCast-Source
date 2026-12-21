import assert from 'node:assert/strict';
import { spawn } from 'node:child_process';
import { once } from 'node:events';
import { createServer } from 'node:http';
import { mkdtempSync, rmSync, writeFileSync } from 'node:fs';
import { join } from 'node:path';
import { tmpdir } from 'node:os';
import { setTimeout as wait } from 'node:timers/promises';
import { gateway } from '../backend/gateway.mjs';
const tmp = mkdtempSync(join(tmpdir(), 'jellycast-setup-browser-'));
let targetedEpisodeRequests = 0;
const plex = createServer(async (req, res) => {
    const url = new URL(req.url, 'http://localhost');
    let body;
    if (url.pathname === '/library/sections') body = { Directory: [
        { key:'1', title:'Films', type:'movie' }, { key:'2', title:'TV Programmes', type:'show' },
    ] };
    else if (url.pathname === '/library/sections/2/all') {
        if (url.searchParams.get('type') === '2') {
            if (url.searchParams.get('X-Plex-Container-Start') === '0') await wait(400);
            const rows = [{ ratingKey:'10', title:'Fixture series', studio:'Broadcast One', Genre:[{tag:'Comedy'}] },
                ...Array.from({length:1055}, (_, index) => ({ratingKey:String(100+index), title:'Fixture show ' + index}))];
            const start = Number(url.searchParams.get('X-Plex-Container-Start'));
            body = { Metadata: rows.slice(start,start+50) };
        } else {
            body = { Metadata:[{ ratingKey:'11', title:'Episode One', duration:1800000, grandparentRatingKey:'10', grandparentTitle:'Fixture series' }] };
        }
    }
    else if (url.pathname === '/library/metadata/10/allLeaves') {
        targetedEpisodeRequests++;
        body = {Metadata:[{ratingKey:'11',title:'Episode One',duration:1800000,grandparentRatingKey:'10',grandparentTitle:'Fixture series',parentIndex:1,index:1},
            {ratingKey:'12',title:'Episode Two',duration:1800000,grandparentRatingKey:'10',grandparentTitle:'Fixture series',parentIndex:1,index:2}]};
    }
    else if (url.pathname === '/library/sections/1/all') body = { Metadata: [] };
    else if (url.pathname === '/playlists') body = { Metadata: [] };
    else if (url.pathname === '/library/sections/2/collections') body = { Metadata: [{ratingKey:'71', title:'Weekend favourites'}] };
    else if (url.pathname === '/library/metadata/71/children') body = { Metadata: [{ratingKey:'10'}] };
    else return res.writeHead(404).end();
    res.end(JSON.stringify({ MediaContainer: body }));
});
plex.listen(0, '127.0.0.1');
await once(plex, 'listening');
const { server } = gateway({ upstream:'http://127.0.0.1:' + plex.address().port, token:'fixture', key:'admin-fixture',
    scheduleFile:':memory:' });
server.listen(0, '127.0.0.1');
await once(server, 'listening');
const base = 'http://127.0.0.1:' + server.address().port;
const chrome = spawn(process.env.JELLYCAST_TEST_CHROME ?? 'C:/Program Files/Google/Chrome/Application/chrome.exe',
    ['--headless', '--disable-gpu', '--no-first-run', '--no-default-browser-check', '--remote-debugging-pipe', '--user-data-dir=' + tmp],
    { stdio:['ignore','ignore','ignore','pipe','pipe'], windowsHide:true });
let sequence = 0;
const pending = new Map();
let buffer = '';
chrome.stdio[4].setEncoding('utf8');
chrome.stdio[4].on('data', data => {
    buffer += data;
    let end;
    while ((end = buffer.indexOf('\0')) >= 0) {
        const response = JSON.parse(buffer.slice(0, end));
        buffer = buffer.slice(end + 1);
        pending.get(response.id)?.(response);
        pending.delete(response.id);
    }
});
async function cdp(method, params={}, sessionId) {
    const id = ++sequence;
    const response = await Promise.race([
        new Promise(resolve => {
            pending.set(id, resolve);
            chrome.stdio[3].write(JSON.stringify({ id, method, params, sessionId }) + '\0');
        }),
        wait(5000, undefined, {ref:false}).then(() => { throw Error('Timed out: ' + method); }),
    ]);
    if (response.error) throw Error(response.error.message);
    return response.result;
}
try {
    const ticket = await (await fetch(base + '/lab/admin-ticket', {method:'POST',
        headers:{Authorization:'Bearer admin-fixture'}})).json();
    const { targetId } = await cdp('Target.createTarget', {url:'about:blank'});
    const { sessionId } = await cdp('Target.attachToTarget', {targetId,flatten:true});
    await cdp('Page.navigate', {url:base + ticket.path}, sessionId);
    async function evaluate(expression) {
        const result = await cdp('Runtime.evaluate', {expression,returnByValue:true,awaitPromise:true}, sessionId);
        if (result.exceptionDetails) throw Error(result.exceptionDetails.exception?.description ?? result.exceptionDetails.text);
        return result.result.value;
    }
    async function eventually(expression) {
        for (let attempt=0;attempt<30;attempt++) {
            if (await evaluate(expression)) return;
            await wait(100);
        }
        throw Error('Missing browser state: '+expression+' '+await evaluate('document.body.innerText.slice(0,1100)'));
    }
    await eventually('document.querySelectorAll("#setup-libraries input").length === 2 && !document.getElementById("library-setup").hidden');
    assert.equal(await evaluate('document.querySelectorAll("#setup-libraries input").length'), 2);
    assert.equal(await evaluate('document.getElementById("confirm-library-setup").disabled'), true);
    await evaluate('Array.from(document.querySelectorAll("#setup-libraries input")).find(input => input.value === "2").click()');
    assert.equal(await evaluate('document.getElementById("confirm-library-setup").disabled'), false);
    await evaluate('document.getElementById("confirm-library-setup").click()');
    await eventually('!document.querySelector("#setup-progress-panel").hidden && document.querySelector("#setup-progress-label").textContent.includes("Scanning TV")');
    await eventually('!document.querySelector("#setup-plan").hidden');
    assert.equal(await evaluate('document.querySelector("#setup-progress-label").textContent'), 'Channel suggestions ready');
    assert.equal(await evaluate('document.querySelector("#channels").options.length'), 0);
    assert.ok(await evaluate('document.querySelector("#setup-candidates").textContent.includes("Weekend favourites")'));
    await evaluate('document.querySelector("#setup-candidates input").click(); document.getElementById("confirm-library-setup").click()');
    await eventually('document.getElementById("status").textContent.includes("Created 1 channels")');
    assert.deepEqual(await evaluate('Array.from(document.querySelector("#channels").options, option => option.text)'),
        ['Comedy']);
    assert.equal(await evaluate('document.getElementById("library-setup").hidden'), true);
    await evaluate('document.querySelector("#dashboard-tab").click()');
    await eventually('document.querySelector("#dashboard-metrics").textContent.includes("Total channels")');
    await evaluate('document.querySelector("#create-tab").click(); document.querySelector("#channel-name-field input").value = "Panel shows"; document.querySelector("#wizard-next").click()');
    await eventually('document.querySelectorAll("#items > .programme-group").length >= 50');
    await evaluate('document.querySelector("#items").scrollTop = document.querySelector("#items").scrollHeight');
    await eventually('document.querySelectorAll("#items > .programme-group").length >= 100');
    await evaluate('document.querySelector("#items > .programme-group > button").click()');
    await eventually('document.querySelector("#selected-count").textContent.startsWith("2 selected")');
    assert.equal(targetedEpisodeRequests,1);
    await evaluate('document.querySelector("#wizard-next").click()');
    await eventually('!document.querySelector("#wizard-lineup").hidden');
    await evaluate('document.querySelector("#wizard-repeat").value="once"; const mode=document.querySelector("#wizard-lineup-mode"); mode.value="manual"; mode.dispatchEvent(new Event("change")); document.querySelector("#wizard-lineup-items li button:last-child").click(); document.querySelector("#wizard-next").click()');
    await eventually('document.querySelector("#wizard-preview .launch-guide .programme")?.textContent.includes("Episode Two")');
    assert.match(await evaluate('document.querySelector("#wizard-preview .launch-guide .programme").title'), /S1E2/);
    await evaluate('document.querySelector("#wizard-preview .launch-guide .programme").click()');
    await eventually('document.querySelector("#wizard-preview [aria-live]").textContent.includes("S1E2")');
    if (process.env.CHANNELCAST_LAUNCH_PREVIEW) {
        const {data} = await cdp('Page.captureScreenshot',{format:'png'},sessionId);
        writeFileSync(process.env.CHANNELCAST_LAUNCH_PREVIEW,Buffer.from(data,'base64'));
    }
    await evaluate('document.querySelector("#wizard-next").click()');
    await eventually('document.querySelector("#status").textContent === "Channel created."');
    assert.equal(await evaluate('document.querySelector("#channel-rules").elements.repeat.value'), 'once');
    assert.ok(await evaluate('document.querySelector("#lineup-editor li").textContent.includes("Episode Two")'));
    await evaluate('document.querySelector("#scheduling-detail-tab").click()');
    await eventually('document.querySelectorAll("#lineup-timeline .lineup-timeline-tile").length === 2');
    assert.match(await evaluate('document.querySelector("#lineup-timeline .lineup-timeline-tile").title'), /S1E2/);
    await evaluate('document.querySelector("#lineup-timeline .lineup-timeline-tile").click()');
    assert.match(await evaluate('document.querySelector("#lineup-timeline-actions").textContent'), /S1E2.*Remove show from lineup/);
    assert.equal(await evaluate('[...document.querySelectorAll("#lineup-timeline-actions button")].find(b => b.textContent === "Remove show from lineup").disabled'), true);
    await evaluate('const [first, second] = document.querySelectorAll("#lineup-timeline .lineup-timeline-tile"); const dataTransfer = new DataTransfer(); first.dispatchEvent(new DragEvent("dragstart", {dataTransfer})); second.dispatchEvent(new DragEvent("drop", {dataTransfer, cancelable:true}));');
    assert.match(await evaluate('document.querySelector("#lineup-timeline .lineup-timeline-tile").textContent'), /Episode One/);
    await evaluate('const form=document.querySelector("#channel-rules"); form.elements.startMode.value="exact"; form.elements.startMode.dispatchEvent(new Event("change")); form.elements.startsAt.value=new Date(Date.now()+600000-new Date().getTimezoneOffset()*60000).toISOString().slice(0,16); form.requestSubmit()');
    await eventually('document.querySelector("#planned-lineups li")?.textContent.includes("Plays once")');
    assert.match(await evaluate('document.querySelector("#lineup-timeline .lineup-timeline-tile").textContent'), /Episode One/);
    await evaluate('document.querySelector("#weekly-time").value="19:30"; document.querySelector("#weekly-add").click()');
    await eventually('document.querySelector("#weekly-slots").textContent.includes("Monday 19:30 UTC")');
    await evaluate('const slotMode=document.querySelector("#weekly-mode"); slotMode.value="series"; slotMode.dispatchEvent(new Event("change")); const cadence=document.querySelector("#weekly-cadence"); cadence.value="weekdays"; cadence.dispatchEvent(new Event("change")); document.querySelector("#weekly-time").value="18:00"; document.querySelector("#weekly-episode").selectedIndex=1; document.querySelector("#weekly-add").click()');
    await eventually('document.querySelector("#weekly-slots").textContent.includes("Monday to Friday 18:00 UTC") && document.querySelector("#weekly-slots").textContent.includes("Episode Two")');
    await evaluate('document.querySelector("#weekly-reset-series").click()');
    await eventually('document.querySelector("#weekly-slots").textContent.includes("Restart scheduled for")');
    await evaluate('document.querySelector("#settings-tab").click(); const select=document.querySelector("#portal-theme"); select.value="purple"; select.dispatchEvent(new Event("change"))');
    assert.equal(await evaluate('localStorage.getItem("channelcast-portal-theme")'), 'purple');
    assert.equal(await evaluate('document.documentElement.dataset.theme'), 'purple');
    await evaluate('document.querySelector("#view-tab").click()');
    await evaluate('document.querySelector("#channel-back").click(); document.querySelector("#media-tab").click(); document.querySelector("#media-libraries button:nth-child(2)").click()');
    await eventually('document.querySelector("#media-browser .programme-group") !== null');
    const headers = {Authorization:'Bearer admin-fixture','Content-Type':'application/json'};
    for (let start = 0; start < 510; start += 20) {
        await Promise.all(Array.from({length:Math.min(20,510-start)}, (_, index) => fetch(base + '/channels',{
            method:'POST', headers, body:JSON.stringify({name:'Scale channel ' + (start+index), anchor:Date.now()-3600000,
                lineup:[{itemId:'11',title:'Fixture episode',durationMs:1800000}]})}).then(result => assert.equal(result.status,201))));
    }
    const summaries = await (await fetch(base + '/lab/channels',{headers})).json();
    assert.equal(summaries.length,512);
    assert.equal((await fetch(base + '/lab/channels')).status,401);
    assert.equal((await fetch(base + '/lab/channels/bulk',{method:'POST',headers,body:JSON.stringify({
        ids:[summaries[2].id],operation:'duplicate'})})).status,200);
    await cdp('Page.navigate', {url:'about:blank'}, sessionId);
    await cdp('Page.navigate', {url:base+(await (await fetch(base+'/lab/admin-ticket',{method:'POST',headers})).json()).path}, sessionId);
    await eventually('document.querySelector("#dashboard-metrics").textContent.includes("513")');
    await evaluate('document.querySelector("#view-tab").click()');
    assert.equal(await evaluate('document.querySelectorAll(".channel-row").length'),30);
    await evaluate('document.querySelector("#channel-next").click()');
    assert.match(await evaluate('document.querySelector("#channel-page").textContent'), /Page 2 of 18/);
    await evaluate('document.querySelector("#channel-search").value = "Panel shows"; document.querySelector("#channel-search").dispatchEvent(new Event("input")); document.querySelector("#channel-select-page").click(); document.querySelector("#channel-operation").value = "disable"; document.querySelector("#channel-apply").click()');
    await eventually('document.querySelector(".channel-status")?.textContent === "Disabled"');
    await evaluate('document.querySelector("#schedule-filter").value="Panel shows"; document.querySelector("#schedule-tab").click()');
    await eventually('document.querySelectorAll(".timeline-times time").length === 48');
    assert.equal(await evaluate('document.querySelectorAll(".schedule-row").length'),2);
    assert.ok(await evaluate('document.querySelector("#schedule-scroll").scrollWidth > document.querySelector("#schedule-scroll").clientWidth'));
    await evaluate('document.querySelector("#schedule-filter").value=""; document.querySelector("#schedule-filter").dispatchEvent(new Event("input"))');
    await eventually('document.querySelectorAll(".schedule-row").length === 514');
    await evaluate('document.querySelector("#viewers-tab").click(); document.querySelector("#viewer").elements.name.value="fixture-user"; document.querySelector("#viewer").elements.password.value="test-fixture-password"; document.querySelector("#viewer").requestSubmit()');
    await eventually('document.querySelector("#viewer-list").textContent.includes("fixture-user")');
    assert.match(await evaluate('document.querySelector("#viewer-list").textContent'), /All enabled channels/);
    await eventually('document.querySelector("#viewer-channel-order input") !== null');
    await evaluate('document.querySelector("#viewer-channel-order input").click(); document.querySelector("#viewer-channel-order li button:nth-of-type(2)").click(); document.querySelector("#viewer-preferences").requestSubmit()');
    await eventually('document.querySelector("#status").textContent.includes("Shared channel preferences saved")');
    const pref = await (await fetch(base + '/accounts/fixture-user/channel-preferences',{headers})).json();
    assert.equal(pref.favourites.length, 1);
    assert.equal(pref.order[1], pref.favourites[0]);
    assert.equal((await fetch(base + '/accounts/fixture-user/channel-preferences')).status,401);
    const loggedIn = await (await fetch(base + '/auth/login',{method:'POST',headers:{'Content-Type':'application/json'},
        body:JSON.stringify({name:'fixture-user',password:'test-fixture-password'})})).json();
    const own = { Authorization:'Bearer ' + loggedIn.token, 'Content-Type':'application/json' };
    assert.deepEqual(await (await fetch(base + '/viewer/channel-preferences',{headers:own})).json(), pref);
    assert.equal((await fetch(base + '/accounts/fixture-user/channel-preferences',{headers:own})).status,403);
    assert.equal((await fetch(base + '/lab/channels/' + summaries[0].id + '/statistics',{headers})).status,200);
    await cdp('Emulation.setDeviceMetricsOverride',{width:390,height:844,deviceScaleFactor:1,mobile:false},sessionId);
    assert.ok(await evaluate('document.documentElement.scrollWidth <= innerWidth'));
    await evaluate('document.querySelector("#view-tab").click()');
    assert.ok(await evaluate('document.documentElement.scrollWidth <= innerWidth'));
    await cdp('Emulation.setDeviceMetricsOverride',{width:1366,height:900,deviceScaleFactor:1,mobile:false},sessionId);
    await evaluate('document.querySelector("#channel-search").value=""; document.querySelector("#channel-search").dispatchEvent(new Event("input"))');
    await evaluate('document.querySelector("#settings-tab").click(); document.querySelector("#portal-background").value="#182131"; document.querySelector("#portal-accent").value="#EABD61"; document.querySelector("#portal-colour-save").click()');
    assert.equal(await evaluate('getComputedStyle(document.documentElement).getPropertyValue("--background").trim()'), '#182131');
    assert.equal(await evaluate('getComputedStyle(document.documentElement).getPropertyValue("--primary").trim()'), '#EABD61');
    assert.equal(await evaluate('JSON.parse(localStorage.getItem("channelcast-portal-colours")).accent'), '#EABD61');
    await evaluate('document.querySelector("#portal-colour-reset").click()');
    assert.equal(await evaluate('document.documentElement.style.getPropertyValue("--background")'), '');
    const screenshot = process.env.JELLYCAST_TEST_SCREENSHOT;
    if (screenshot) {
        const {data} = await cdp('Page.captureScreenshot',{format:'png'},sessionId);
        writeFileSync(screenshot,Buffer.from(data,'base64'));
    }
    console.log('Chromium passed setup, wizard, catalogue scrolling, 513 channels, bulk disable, full-day guide and 390px layout.');
} finally {
    await cdp('Browser.close').catch(() => chrome.kill());
    server.close();
    plex.close();
    try { rmSync(tmp,{recursive:true,force:true}); } catch {}
}
