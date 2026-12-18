'use strict';
/**
 * 站内信「我的消息」页（接口约定 inbox-management-api.md）：
 * - 分页查询参数：空的筛选项不带；关键字去首尾空白、最多 50 个字；改筛选回到第 1 页并清空勾选；
 * - 未读加粗带圆点；点标题展开内容（按文本显示）并标为已读、刷新铃铛未读数；有 linkPath 才有「前往」；
 * - 勾选：全选本页 / 部分勾选（半选）/ 已选条数；批量标为已读、批量删除（先确认）、单条删除（先确认）；
 * - 清空已读：先取已读总数写进确认框，没有已读消息时只提示；
 * - 分页沿用公共分页栏；删光最后一页时退回上一页；
 * - 铃铛下拉底部「查看全部」打开 /inbox；中英文文案。
 * 社区版不提审批、扩展注册消息类型见 inbox-message-types.test.js。
 * fixture：fixtures/inbox-page.html（真实 dashboard.html 结构 + i18n、core.js、utils.js、ui.js、inbox.js、inbox-page.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const XSS = '<img src="x" onerror="window.__xss = 1">';

/** 内存里的消息库 + 按接口约定实现的桩；请求记在 window.__calls */
function installApi(messages) {
    return `(() => {
        window.__store = ${JSON.stringify(messages)};
        window.__calls = [];
        window.__notes = [];
        window.notify = (msg, type) => { window.__notes.push(String(msg)); };
        const json = body => Promise.resolve(new Response(JSON.stringify(body), { status: 200 }));
        window.__inboxApi = (url, opts) => {
            const method = (opts.method || 'GET').toUpperCase();
            const body = opts.body ? JSON.parse(opts.body) : null;
            window.__calls.push({ method, url, body });
            const u = new URL(url, location.origin);
            const store = window.__store;
            if (u.pathname === '/api/inbox/page') {
                const q = u.searchParams;
                const page = parseInt(q.get('page') || '1', 10), size = parseInt(q.get('size') || '20', 10);
                let list = store.slice();
                if (q.has('readFlag')) list = list.filter(m => String(m.readFlag) === q.get('readFlag'));
                if (q.has('msgType')) list = list.filter(m => m.msgType === q.get('msgType'));
                if (q.has('keyword')) list = list.filter(m => (m.title + ' ' + (m.content || '')).includes(q.get('keyword')));
                return json({ total: list.length, page, size, records: list.slice((page - 1) * size, page * size) });
            }
            if (u.pathname === '/api/inbox/unread-count') return json({ count: store.filter(m => m.readFlag === 0).length });
            if (u.pathname === '/api/inbox/read') {
                let n = 0; store.forEach(m => { if (body.ids.includes(m.id) && m.readFlag === 0) { m.readFlag = 1; n++; } });
                return json({ success: true, updated: n });
            }
            if (u.pathname === '/api/inbox/delete') {
                const before = store.length;
                window.__store = store.filter(m => !body.ids.includes(m.id));
                return json({ success: true, deleted: before - window.__store.length });
            }
            if (u.pathname === '/api/inbox/clear-read') {
                const before = store.length;
                window.__store = store.filter(m => m.readFlag !== 1);
                return json({ success: true, deleted: before - window.__store.length });
            }
            if (u.pathname === '/api/inbox/read-all') { store.forEach(m => { m.readFlag = 1; }); return json({ success: true }); }
            const m = u.pathname.match(/^\\/api\\/inbox\\/(\\d+)\\/read$/);
            if (m) { store.forEach(x => { if (String(x.id) === m[1]) x.readFlag = 1; }); return json({ success: true }); }
            return json({});
        };
        document.querySelectorAll('.content-section').forEach(s => s.classList.remove('active'));
        document.getElementById('inbox-section').classList.add('active');
        return true;
    })()`;
}

function msg(id, extra) {
    return Object.assign({ id, title: '消息 ' + id, content: '内容 ' + id, msgType: 'pipeline', readFlag: 0,
        createTime: '2026-12-17 10:0' + (id % 10) + ':00', linkPath: null }, extra || {});
}

const SAMPLE = [
    msg(3, { title: '发布成功：demo-order', linkPath: '/pipeline?job=12' }),
    msg(2, { title: '维护通知：今晚升级', msgType: 'system', readFlag: 1 }),
    msg(1, { title: '系统通知', msgType: 'system', content: XSS + '\n第二行' })
];

const load = '(async () => { await loadInboxPage(); return true; })()';
const rows = `Array.from(document.querySelectorAll('#inboxPageList tr.inbox-row')).map(tr => ({
    id: tr.getAttribute('data-id'),
    unread: tr.classList.contains('is-unread'),
    dot: !!tr.querySelector('.inbox-unread-dot'),
    title: tr.querySelector('.inbox-title-text').textContent.trim(),
    type: tr.querySelector('.inbox-col-type').textContent.trim(),
    actions: Array.from(tr.querySelectorAll('.col-actions button')).map(b => b.textContent.trim())
}))`;
const lastPageCall = `window.__calls.filter(c => c.url.indexOf('/api/inbox/page') === 0).map(c => c.url).pop()`;
const sleep = ms => new Promise(r => setTimeout(r, ms));

/** 等确认框出现，返回文字并点确认 / 取消 */
async function answerConfirm(page, ok) {
    await page.waitFor(`!!document.querySelector('.ui-dialog .ui-dialog-message')`);
    const text = await page.eval(`document.querySelector('.ui-dialog .ui-dialog-message').textContent`);
    await page.eval(`(() => { const btns = document.querySelectorAll('.ui-dialog .ui-dialog-footer button');
        (${ok ? "Array.from(btns).find(b => b.classList.contains('btn-primary'))" : "Array.from(btns).find(b => !b.classList.contains('btn-primary'))"}).click(); return true; })()`);
    return text;
}

suite('站内信：我的消息页', '/__test__/core/inbox-page.html', ({ test }) => {
    test('查询参数：空的筛选项不带，关键字去首尾空白、最多 50 个字', async page => {
        const r = await page.eval(`({
            plain: buildInboxPageQuery({ page: 1, size: 20, readFlag: '', msgType: '', keyword: '   ' }),
            full: buildInboxPageQuery({ page: 3, size: 50, readFlag: '0', msgType: 'system', keyword: '  上线 demo ' }),
            read: buildInboxPageQuery({ page: 0, size: 20, readFlag: '1', msgType: '', keyword: '' }),
            bad: buildInboxPageQuery({ page: 1, size: 20, readFlag: '2', msgType: '', keyword: '' }),
            long: new URLSearchParams(buildInboxPageQuery({ page: 1, size: 20, keyword: 'x'.repeat(60) })).get('keyword').length
        })`);
        assert.strictEqual(r.plain, 'page=1&size=20');
        assert.strictEqual(r.full, 'page=3&size=50&readFlag=0&msgType=system&keyword=%E4%B8%8A%E7%BA%BF+demo');
        assert.strictEqual(r.read, 'page=1&size=20&readFlag=1');
        assert.strictEqual(r.bad, 'page=1&size=20');
        assert.strictEqual(r.long, 50);
    });

    test('列表：未读加粗带圆点，类型显示中文，有 linkPath 才有「前往」', async page => {
        await page.eval(installApi(SAMPLE));
        await page.eval(load);
        const r = await page.eval(rows);
        assert.deepStrictEqual(r.map(x => [x.id, x.unread, x.dot, x.type]),
            [['3', true, true, '流水线'], ['2', false, false, '系统'], ['1', true, true, '系统']]);
        assert.deepStrictEqual(r[0].actions, ['查看', '前往', '删除']);
        assert.deepStrictEqual(r[1].actions, ['查看', '删除']);
        const weight = await page.eval(`({
            unread: getComputedStyle(document.querySelector('tr[data-id="3"] .inbox-title-btn')).fontWeight,
            read: getComputedStyle(document.querySelector('tr[data-id="2"] .inbox-title-btn')).fontWeight
        })`);
        assert.strictEqual(weight.unread, '600');
        assert.strictEqual(weight.read, '400');
        assert.match(await page.eval(`document.getElementById('inboxPagePager').textContent`), /共 3 条/);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('筛选：已读状态、类型、关键字都带进请求，并回到第 1 页、清空勾选', async page => {
        await page.eval(installApi(SAMPLE));
        await page.eval(load);
        await page.eval(`(gotoInboxPage(2), true)`);
        await page.eval(`(toggleInboxSelect(3, true), true)`);
        await page.click('[data-inbox-read="0"]');
        await page.waitFor(`/readFlag=0/.test(${lastPageCall})`);
        assert.match(await page.eval(lastPageCall), /^\/api\/inbox\/page\?page=1&size=20&readFlag=0$/);
        assert.deepStrictEqual(await page.eval(`inboxSelectedIds()`), []);
        const pressed = await page.eval(`Array.from(document.querySelectorAll('[data-inbox-read]')).map(b => b.getAttribute('aria-pressed'))`);
        assert.deepStrictEqual(pressed, ['false', 'true', 'false']);

        await page.eval(`(() => { const s = document.getElementById('inboxTypeFilter'); s.value = 'system'; s.dispatchEvent(new Event('change')); return true; })()`);
        await page.waitFor(`/msgType=system/.test(${lastPageCall})`);
        await page.eval(`(() => { const i = document.getElementById('inboxKeywordInput'); i.value = '  通知 '; i.dispatchEvent(new Event('input')); return true; })()`);
        await page.waitFor(`/keyword=/.test(${lastPageCall})`);
        assert.strictEqual(await page.eval(lastPageCall), '/api/inbox/page?page=1&size=20&readFlag=0&msgType=system&keyword=%E9%80%9A%E7%9F%A5');
        assert.deepStrictEqual((await page.eval(rows)).map(x => x.id), ['1']);
    });

    test('没有消息 / 没有符合条件的消息：空状态文字不同', async page => {
        await page.eval(installApi([]));
        await page.eval(load);
        assert.match(await page.eval(`document.getElementById('inboxPageList').textContent`), /还没有消息/);
        await page.eval(`(setInboxReadFilter('0'), true)`);
        await page.waitFor(`/没有符合条件的消息/.test(document.getElementById('inboxPageList').textContent)`);
    });

    test('勾选：全选本页、部分勾选是半选、显示已选条数，取消选择后批量栏隐藏', async page => {
        await page.eval(installApi(SAMPLE));
        await page.eval(load);
        const bar = `(() => { const b = document.getElementById('inboxBulkBar'); const a = document.getElementById('inboxSelectAll');
            return { hidden: b.hidden, text: b.querySelector('[data-inbox-selected-count]').textContent, all: a.checked, half: a.indeterminate,
                     boxes: Array.from(document.querySelectorAll('.inbox-row-check')).map(c => c.checked) }; })()`;
        assert.strictEqual((await page.eval(bar)).hidden, true);
        await page.click('#inboxSelectAll');
        let s = await page.eval(bar);
        assert.deepStrictEqual(s, { hidden: false, text: '已选 3 条', all: true, half: false, boxes: [true, true, true] });
        await page.click('tr[data-id="2"] .inbox-row-check');
        s = await page.eval(bar);
        assert.deepStrictEqual([s.text, s.all, s.half], ['已选 2 条', false, true]);
        assert.deepStrictEqual(await page.eval(`inboxSelectedIds()`), [3, 1]);
        await page.click('.inbox-bulk-clear');
        s = await page.eval(bar);
        assert.deepStrictEqual([s.hidden, s.all, s.half, s.boxes], [true, false, false, [false, false, false]]);
    });

    test('批量标为已读：提交勾选的 id，刷新列表和铃铛未读数', async page => {
        await page.eval(installApi(SAMPLE));
        await page.eval(load);
        await page.click('#inboxSelectAll');
        await page.eval(`(async () => { await batchReadInbox(); return true; })()`);
        const calls = await page.eval(`window.__calls`);
        const post = calls.find(c => c.url === '/api/inbox/read');
        assert.deepStrictEqual(post.body, { ids: [3, 2, 1] });
        assert.ok(calls.some(c => c.url === '/api/inbox/unread-count'), '要刷新铃铛未读数');
        assert.deepStrictEqual((await page.eval(rows)).map(x => x.unread), [false, false, false]);
        assert.ok((await page.eval('window.__notes')).includes('已标为已读 2 条'));
        assert.strictEqual(await page.eval(`document.getElementById('inboxBulkBar').hidden`), true);
    });

    test('批量删除：先确认（写明条数），取消不删；确认后提交 id 并刷新', async page => {
        await page.eval(installApi(SAMPLE));
        await page.eval(load);
        await page.click('tr[data-id="3"] .inbox-row-check');
        await page.click('tr[data-id="1"] .inbox-row-check');
        await page.eval(`(window.__p = batchDeleteInbox(), true)`);
        assert.strictEqual(await answerConfirm(page, false), '删除选中的 2 条消息？删除后不能恢复。');
        await page.eval(`window.__p.then(() => true)`);
        assert.ok(!(await page.eval(`window.__calls`)).some(c => c.url === '/api/inbox/delete'), '取消时不能删除');

        await page.eval(`(window.__p = batchDeleteInbox(), true)`);
        await answerConfirm(page, true);
        await page.eval(`window.__p.then(() => true)`);
        const post = (await page.eval(`window.__calls`)).find(c => c.url === '/api/inbox/delete');
        assert.deepStrictEqual(post.body, { ids: [3, 1] });
        assert.deepStrictEqual((await page.eval(rows)).map(x => x.id), ['2']);
        assert.ok((await page.eval(`window.__calls`)).some(c => c.url === '/api/inbox/unread-count'));
    });

    test('单条删除：确认后只删这一条', async page => {
        await page.eval(installApi(SAMPLE));
        await page.eval(load);
        await page.eval(`(window.__p = deleteInboxMessage(2), true)`);
        assert.strictEqual(await answerConfirm(page, true), '删除这条消息？删除后不能恢复。');
        await page.eval(`window.__p.then(() => true)`);
        assert.deepStrictEqual((await page.eval(`window.__calls`)).find(c => c.url === '/api/inbox/delete').body, { ids: [2] });
        assert.deepStrictEqual((await page.eval(rows)).map(x => x.id), ['3', '1']);
    });

    test('点标题展开：内容按文本显示（保留换行），未读的标为已读并刷新铃铛；再点收起', async page => {
        await page.eval(installApi(SAMPLE));
        await page.eval(load);
        await page.click('tr[data-id="1"] .inbox-title-btn');
        await page.waitFor(`window.__calls.some(c => c.url === '/api/inbox/1/read')`);
        await page.waitFor(`window.__calls.some(c => c.url === '/api/inbox/unread-count')`);
        const r = await page.eval(`(() => {
            const d = document.querySelector('tr[data-detail-for="1"] .inbox-detail');
            return { text: d.textContent, imgs: d.querySelectorAll('img').length, ws: getComputedStyle(d).whiteSpace,
                     unread: document.querySelector('tr[data-id="1"]').classList.contains('is-unread'),
                     btn: document.querySelector('tr[data-id="1"] .col-actions button').textContent.trim(),
                     xss: window.__xss === undefined ? null : window.__xss };
        })()`);
        assert.strictEqual(r.text, XSS + '\n第二行');
        assert.strictEqual(r.imgs, 0);
        assert.strictEqual(r.ws, 'pre-wrap');
        assert.strictEqual(r.unread, false);
        assert.strictEqual(r.btn, '收起');
        assert.strictEqual(r.xss, null);
        await page.click('tr[data-id="1"] .inbox-title-btn');
        assert.strictEqual(await page.eval(`!!document.querySelector('tr[data-detail-for="1"]')`), false);
        // 已读的消息展开时不再请求标为已读
        await page.click('tr[data-id="2"] .inbox-title-btn');
        assert.ok(!(await page.eval(`window.__calls`)).some(c => c.url === '/api/inbox/2/read'));
    });

    test('清空已读：先取已读总数写进确认框；没有已读消息时只提示', async page => {
        await page.eval(installApi(SAMPLE.concat([msg(4, { readFlag: 1 })])));
        await page.eval(load);
        await page.eval(`(window.__p = clearReadInbox(), true)`);
        assert.strictEqual(await answerConfirm(page, true), '清空全部 2 条已读消息？未读消息不受影响，删除后不能恢复。');
        await page.eval(`window.__p.then(() => true)`);
        const calls = await page.eval(`window.__calls`);
        assert.ok(calls.some(c => c.url === '/api/inbox/page?readFlag=1&size=1'), JSON.stringify(calls.map(c => c.url)));
        assert.ok(calls.some(c => c.url === '/api/inbox/clear-read' && c.method === 'POST'));
        assert.deepStrictEqual((await page.eval(rows)).map(x => x.id), ['3', '1']);

        await page.eval(`(async () => { await clearReadInbox(); return true; })()`);
        assert.ok((await page.eval('window.__notes')).includes('没有已读消息'));
        assert.strictEqual(await page.eval(`!!document.querySelector('.ui-dialog')`), false);
    });

    test('分页：沿用公共分页栏；每页条数可选；删光最后一页时退回上一页', async page => {
        const many = Array.from({ length: 45 }, (_, i) => msg(45 - i));
        await page.eval(installApi(many));
        await page.eval(load);
        assert.match(await page.eval(`document.getElementById('inboxPagePager').textContent`), /共 45 条，第 1 \/ 3 页/);
        await page.eval(`(async () => { gotoInboxPage(3); return true; })()`);
        await page.waitFor(`document.querySelectorAll('#inboxPageList tr.inbox-row').length === 5`);
        await page.click('#inboxSelectAll');
        await page.eval(`(window.__p = batchDeleteInbox(), true)`);
        await answerConfirm(page, true);
        await page.eval(`window.__p.then(() => true)`);
        await page.waitFor(`/第 2 \\/ 2 页/.test(document.getElementById('inboxPagePager').textContent)`);
        assert.strictEqual(await page.eval(`document.querySelectorAll('#inboxPageList tr.inbox-row').length`), 20);
        await page.eval(`(changeInboxPageSize(50), true)`);
        await page.waitFor(`/size=50/.test(${lastPageCall})`);
        assert.match(await page.eval(lastPageCall), /page=1&size=50/);
    });

    test('铃铛下拉底部有「查看全部」，点了关闭下拉并打开 /inbox', async page => {
        await page.eval(installApi(SAMPLE));
        const r = await page.eval(`(() => {
            window.__nav = [];
            window.sectionOfHref = href => href === '/inbox' ? 'inbox' : null;
            window.navigateToHref = href => { window.__nav.push(href); };
            window.afterLeaveConfirmed = action => action();
            const panel = document.getElementById('inboxDropdown');
            panel.style.display = 'block';
            const btn = panel.querySelector('.inbox-dropdown-footer .inbox-view-all');
            const text = btn.textContent.trim();
            btn.click();
            return { text, nav: window.__nav, shown: panel.style.display };
        })()`);
        assert.deepStrictEqual(r, { text: '查看全部', nav: ['/inbox'], shown: 'none' });
    });

    test('路由：/inbox 在路由表里、左侧菜单里没有；进入页面显示区块并加载第 1 页', async page => {
        await page.eval(installApi(SAMPLE));
        const r = await page.eval(`(() => {
            const route = window.OPSFLOW_CORE_ROUTES.find(x => x.section === 'inbox');
            return { route: route && { path: route.path, loader: route.loader, menu: route.menu },
                     menuItems: document.querySelectorAll('.menu-item[data-section="inbox"]').length,
                     section: sectionOfHref('/inbox') };
        })()`);
        assert.deepStrictEqual(r, { route: { path: '/inbox', loader: 'loadInboxPage', menu: false }, menuItems: 0, section: 'inbox' });
        await page.eval(`(document.getElementById('inbox-section').classList.remove('active'), showSection('inbox', null, { updateHistory: false }), true)`);
        await page.waitFor(`document.querySelectorAll('#inboxPageList tr.inbox-row').length === 3`);
        assert.strictEqual(await page.eval(`document.getElementById('inbox-section').classList.contains('active')`), true);
        assert.match(await page.eval(`window.__calls.map(c => c.url).join(' ')`), /\/api\/inbox\/page\?page=1&size=20/);
    });

    test('英文界面：页面、筛选、操作和确认框都是英文', async page => {
        await page.eval(installApi(SAMPLE));
        await page.eval(`(setLocale('en'), true)`);
        await page.eval(load);
        await page.click('#inboxSelectAll');
        const r = await page.eval(`(() => {
            const sec = document.getElementById('inbox-section');
            return { title: sec.querySelector('h2').textContent.trim(),
                     filters: Array.from(sec.querySelectorAll('[data-inbox-read]')).map(b => b.textContent.trim()),
                     type: (${rows})[1].type, actions: (${rows})[0].actions,
                     bulk: document.querySelector('#inboxBulkBar [data-inbox-selected-count]').textContent,
                     viewAll: document.querySelector('.inbox-view-all').textContent.trim(),
                     text: sec.innerText };
        })()`);
        assert.strictEqual(r.title, 'My messages');
        assert.deepStrictEqual(r.filters, ['All', 'Unread', 'Read']);
        assert.strictEqual(r.type, 'System');
        assert.deepStrictEqual(r.actions, ['View', 'Open', 'Delete']);
        assert.strictEqual(r.bulk, '3 selected');
        assert.strictEqual(r.viewAll, 'View all');
        // 只有消息本身（测试数据）是中文
        const chrome = r.text.replace(/发布成功：demo-order|维护通知：今晚升级|系统通知/g, '');
        assert.doesNotMatch(chrome, /[\u4e00-\u9fff]/, chrome);
        await page.eval(`(window.__p = batchDeleteInbox(), true)`);
        assert.strictEqual(await answerConfirm(page, false), 'Delete the 3 selected messages? This cannot be undone.');
    });
});
