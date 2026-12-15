'use strict';
/**
 * 已登录时打开登录页（如书签、浏览器后退）：直接回到控制台（有 next 去 next），不再显示登录框（UF-30）。
 * fixture：fixtures/login-two-factor.html（真实的 i18n.js、login.js）；user 参数控制 /api/auth/user 的返回，
 * 返回前把 replaceLocation 换成记录函数，避免真的跳走。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

async function release(page) {
    await page.waitFor(`typeof window.__releaseUser === 'function'`);
    await page.eval(`(() => {
        window.__replaced = [];
        window.replaceLocation = url => { window.__replaced.push(url); };
        window.__releaseUser();
        return true;
    })()`);
}

suite('登录页：已登录', '/__test__/core/login-two-factor.html?user=authed&next=%2Fpipeline', ({ test }) => {
    test('已登录时跳到 next', async page => {
        await release(page);
        await page.waitFor(`window.__replaced.length > 0`);
        assert.deepStrictEqual(await page.eval(`window.__replaced`), ['/pipeline']);
    });
});

suite('登录页：已登录、无 next', '/__test__/core/login-two-factor.html?user=authed', ({ test }) => {
    test('已登录时跳到首页', async page => {
        await release(page);
        await page.waitFor(`window.__replaced.length > 0`);
        assert.deepStrictEqual(await page.eval(`window.__replaced`), ['/statistics']);
    });
});

suite('登录页：未登录', '/__test__/core/login-two-factor.html?user=anon', ({ test }) => {
    test('未登录时留在登录页', async page => {
        await release(page);
        await page.eval(`new Promise(r => setTimeout(r, 50))`);
        assert.deepStrictEqual(await page.eval(`window.__replaced`), []);
    });
});

suite('登录页：会话过期跳回时不检查', '/__test__/core/login-two-factor.html?user=authed&reason=expired', ({ test }) => {
    test('带 reason=expired 不请求 /api/auth/user', async page => {
        await page.waitFor(`document.getElementById('errorMsg').textContent !== ''`);
        assert.strictEqual(await page.eval(`window.__requests.includes('/api/auth/user')`), false);
    });
});
