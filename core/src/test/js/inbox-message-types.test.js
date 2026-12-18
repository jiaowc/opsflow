'use strict';
/**
 * 「我的消息」页的消息类型（走查 W4）：社区版没有审批功能，页面说明、空状态、类型筛选都不提审批（中英文）；
 * 审批类型由企业版扩展用 registerInboxMessageType 注册，注册后筛选里多一项、列表的类型列显示其名称；
 * 没注册过的类型按原值显示。
 * fixture：fixtures/inbox-page.html（真实 dashboard.html 结构 + i18n、core.js、utils.js、ui.js、inbox.js、inbox-page.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

function api(messages) {
    return `(() => {
        const json = body => Promise.resolve(new Response(JSON.stringify(body), { status: 200 }));
        window.__inboxApi = url => {
            const u = new URL(url, location.origin);
            if (u.pathname === '/api/inbox/page') {
                let list = ${JSON.stringify(messages)};
                if (u.searchParams.has('msgType')) list = list.filter(m => m.msgType === u.searchParams.get('msgType'));
                return json({ total: list.length, page: 1, size: 20, records: list });
            }
            if (u.pathname === '/api/inbox/unread-count') return json({ count: 0 });
            return json([]);
        };
        document.querySelectorAll('.content-section').forEach(s => s.classList.remove('active'));
        document.getElementById('inbox-section').classList.add('active');
        return true;
    })()`;
}

const load = '(async () => { await loadInboxPage(); return true; })()';
const MSGS = [
    { id: 2, title: '待你审批：上线 demo-pay', content: '', msgType: 'approval', readFlag: 1, createTime: '2026-12-17 10:02:00' },
    { id: 1, title: '发布成功', content: '', msgType: 'pipeline', readFlag: 1, createTime: '2026-12-17 10:01:00' }
];
const options = `Array.from(document.querySelectorAll('#inboxTypeFilter option')).map(o => [o.value, o.textContent.trim()])`;
const types = `Array.from(document.querySelectorAll('#inboxPageList tr.inbox-row .inbox-col-type')).map(td => td.textContent.trim())`;
const pageText = `(() => {
    const sec = document.getElementById('inbox-section');
    return sec.querySelector('.section-subtitle').textContent + '\\n' + document.getElementById('inboxPageList').textContent + '\\n'
        + Array.from(sec.querySelectorAll('#inboxTypeFilter option')).map(o => o.textContent).join(' ');
})()`;
const REGISTER = `(() => {
    OpsFlowI18n.register({ zh: { 'test.inbox.type.approval': '审批' }, en: { 'test.inbox.type.approval': 'Approval' } });
    registerInboxMessageType('approval', 'test.inbox.type.approval');
    return true;
})()`;

suite('站内信：消息类型（社区版不提审批）', '/__test__/core/inbox-page.html', ({ test }) => {
    test('社区版：页面说明、空状态、类型筛选都不提审批', async page => {
        await page.eval(api([]));
        await page.eval(load);
        const text = await page.eval(pageText);
        assert.doesNotMatch(text, /审批/, text);
        assert.deepStrictEqual(await page.eval(options), [['', '全部类型'], ['pipeline', '流水线'], ['system', '系统']]);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('社区版英文界面：不提 approval', async page => {
        await page.eval(api([]));
        await page.eval(`(setLocale('en'), true)`);
        await page.eval(load);
        const text = await page.eval(pageText);
        assert.doesNotMatch(text, /approv/i, text);
        assert.deepStrictEqual((await page.eval(options)).map(o => o[0]), ['', 'pipeline', 'system']);
    });

    test('没注册过的类型按原值显示', async page => {
        await page.eval(api(MSGS));
        await page.eval(load);
        assert.deepStrictEqual(await page.eval(types), ['approval', '流水线']);
    });

    test('扩展注册类型后：筛选里多一项，列表显示名称，切到英文也跟着变；重复注册不重复加', async page => {
        await page.eval(api(MSGS));
        await page.eval(REGISTER);
        await page.eval(REGISTER);
        await page.eval(load);
        assert.deepStrictEqual(await page.eval(options),
            [['', '全部类型'], ['pipeline', '流水线'], ['system', '系统'], ['approval', '审批']]);
        assert.deepStrictEqual(await page.eval(types), ['审批', '流水线']);
        await page.eval(`(setLocale('en'), true)`);
        await page.eval(load);
        assert.deepStrictEqual((await page.eval(options)).pop(), ['approval', 'Approval']);
        assert.deepStrictEqual(await page.eval(types), ['Approval', 'Pipeline']);
        assert.deepStrictEqual(page.errors(), []);
    });
});
