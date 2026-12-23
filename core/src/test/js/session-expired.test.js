'use strict';
/**
 * 会话过期：页面打开后任何 /api/ 请求返回 401，都统一跳到登录页（只跳一次，带 reason=expired 和 next），
 * 不再由各页面自己显示空状态或整段 JSON。另有列表加载失败的公共渲染函数。
 * fixture：fixtures/session-expired.html（真实的 i18n.js、core.js、utils.js；fetch 桩在 core.js 之前装好）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 按地址前缀应答：rules 为 [前缀, 状态码]；redirectToLogin 换成记录调用 */
async function stub(page, rules) {
    await page.eval(`(() => {
        window.__redirects = [];
        window.redirectToLogin = reason => { window.__redirects.push(reason === undefined ? null : reason); };
        const rules = ${JSON.stringify(rules)};
        window.__respond = url => {
            const hit = rules.find(r => url.indexOf(r[0]) >= 0);
            if (!hit) return new Promise(() => {});
            return Promise.resolve(new Response('{"error":"未登录，请先登录","message":"未登录，请先登录"}', { status: hit[1] }));
        };
        return true;
    })()`);
}

suite('会话过期统一跳登录页', '/__test__/core/session-expired.html', ({ test }) => {
    test('业务接口返回 401：跳登录页一次，原因是 expired，调用方仍拿到 401 响应', async page => {
        await stub(page, [['/api/user/list', 401]]);
        const status = await page.eval(`fetch('/api/user/list').then(r => r.status)`);
        assert.strictEqual(status, 401);
        assert.deepStrictEqual(await page.eval('window.__redirects'), ['expired']);
    });

    test('多个请求同时返回 401：只跳一次', async page => {
        await stub(page, [['/api/', 401]]);
        await page.eval(`Promise.all([fetch('/api/a'), fetch('/api/b'), fetch('/api/c')]).then(() => true)`);
        await page.eval(`fetch('/api/d').then(() => true)`);
        assert.deepStrictEqual(await page.eval('window.__redirects'), ['expired']);
    });

    test('同源绝对地址也算；别的站点的 401 不算', async page => {
        await stub(page, [['/api/x', 401]]);
        await page.eval(`fetch('https://example.com/api/x').then(() => true)`);
        assert.deepStrictEqual(await page.eval('window.__redirects'), []);
        await page.eval(`fetch(location.origin + '/api/x').then(() => true)`);
        assert.deepStrictEqual(await page.eval('window.__redirects'), ['expired']);
    });

    test('登录、取当前用户、退出接口的 401 不跳（由各自的逻辑处理）', async page => {
        await stub(page, [['/api/auth/', 401]]);
        await page.eval(`Promise.all([fetch('/api/auth/login', { method: 'POST' }), fetch('/api/auth/user'), fetch('/api/auth/logout', { method: 'POST' })]).then(() => true)`);
        assert.deepStrictEqual(await page.eval('window.__redirects'), []);
    });

    test('403、500 不跳', async page => {
        await stub(page, [['/api/forbidden', 403], ['/api/broken', 500]]);
        await page.eval(`Promise.all([fetch('/api/forbidden'), fetch('/api/broken')]).then(() => true)`);
        assert.deepStrictEqual(await page.eval('window.__redirects'), []);
    });

    test('登录页地址：带 next（当前页面）和 reason=expired；不传原因时不带 reason', async page => {
        const url = await page.eval(`buildLoginUrl('expired')`);
        const parsed = new URL(url, 'http://x');
        assert.strictEqual(parsed.pathname, '/index.html');
        assert.strictEqual(parsed.searchParams.get('reason'), 'expired');
        assert.strictEqual(parsed.searchParams.get('next'), '/__test__/core/session-expired.html');
        const plain = new URL(await page.eval(`buildLoginUrl()`), 'http://x');
        assert.strictEqual(plain.searchParams.get('reason'), null);
        assert.strictEqual(plain.searchParams.get('next'), '/__test__/core/session-expired.html');
    });

    test('列表加载失败：整行显示「加载失败：原因」，错误样式，原因按文字显示（不当 HTML）', async page => {
        const r = await page.eval(`(() => {
            const tbody = document.getElementById('list');
            renderListLoadFailed(tbody, 5, '<b>无权限</b>');
            const td = tbody.querySelector('td');
            return { rows: tbody.rows.length, colspan: td.getAttribute('colspan'), text: td.textContent,
                     error: td.classList.contains('is-error'), bold: !!td.querySelector('b'),
                     expected: t('common.loadFailedWith', { reason: '<b>无权限</b>' }) };
        })()`);
        assert.strictEqual(r.rows, 1);
        assert.strictEqual(r.colspan, '5');
        assert.strictEqual(r.text, r.expected);
        assert.strictEqual(r.error, true);
        assert.strictEqual(r.bold, false);
    });

    test('列表提示行：普通提示（如暂无数据）不带错误样式，会替换掉原有行', async page => {
        const r = await page.eval(`(() => {
            const tbody = document.getElementById('list');
            tbody.innerHTML = '<tr><td>旧1</td></tr><tr><td>旧2</td></tr>';
            renderTableMessage(tbody, 3, '暂无数据');
            const td = tbody.querySelector('td');
            return { rows: tbody.rows.length, text: td.textContent, error: td.classList.contains('is-error') };
        })()`);
        assert.deepStrictEqual(r, { rows: 1, text: '暂无数据', error: false });
    });
});
