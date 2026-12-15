'use strict';
/**
 * 单点登录后还要动态码（BP-05）：服务端跳回 /index.html?two_factor=1，登录页直接显示第二步。
 * fixture：fixtures/login-two-factor.html（真实的 i18n.js、login.js，fetch 换成按 stub 参数返回的假数据）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

function state(page) {
    return page.eval(`({
        loginHidden: document.getElementById('loginForm').hidden,
        twoFactorHidden: document.getElementById('twoFactorForm').hidden,
        hint: document.getElementById('twoFactorHint').textContent,
        error: document.getElementById('errorMsg').textContent,
        search: window.location.search
    })`);
}

suite('登录页：单点登录后输入动态码', '/__test__/core/login-two-factor.html?two_factor=1&stub=ok', ({ test }) => {
    test('带 two_factor=1 打开：查询待验证状态后显示动态码表单，地址栏去掉参数', async page => {
        await page.waitFor(`!document.getElementById('twoFactorForm').hidden`);
        const s = await state(page);
        assert.strictEqual(s.loginHidden, true);
        assert.match(s.hint, /alice/);
        assert.strictEqual(s.search, '?stub=ok');
        assert.ok((await page.eval(`window.__requests`)).includes('/api/auth/two-factor/pending'));
    });
});

suite('登录页：单点登录后待验证状态已超时', '/__test__/core/login-two-factor.html?two_factor=1&stub=expired', ({ test }) => {
    test('待验证状态已超时：留在账号密码表单并提示重新登录', async page => {
        await page.waitFor(`document.getElementById('errorMsg').textContent !== ''`);
        const s = await state(page);
        assert.strictEqual(s.twoFactorHidden, true);
        assert.strictEqual(s.loginHidden, false);
        assert.strictEqual(s.error, '验证已超时，请重新登录。');
    });
});

suite('登录页：普通打开', '/__test__/core/login-two-factor.html?stub=ok', ({ test }) => {
    test('不带 two_factor 参数：不查询待验证状态，显示账号密码表单', async page => {
        await page.waitFor(`window.__requests.length > 0`);
        const s = await state(page);
        assert.strictEqual(s.twoFactorHidden, true);
        assert.ok(!(await page.eval(`window.__requests`)).includes('/api/auth/two-factor/pending'));
    });
});
