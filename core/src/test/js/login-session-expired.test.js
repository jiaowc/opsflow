'use strict';
/**
 * 会话过期跳回登录页时（/index.html?reason=expired&next=...）：登录框上方提示「登录已过期」，
 * 地址栏去掉 reason，next 保留（登录后照旧回到原页面）。
 * fixture：fixtures/login-two-factor.html（真实的 i18n.js、login.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

suite('登录页：会话过期跳回', '/__test__/core/login-two-factor.html?reason=expired&next=%2Fpipeline&stub=ok', ({ test }) => {
    test('提示登录已过期，地址栏去掉 reason、保留 next', async page => {
        await page.waitFor(`document.getElementById('errorMsg').textContent !== ''`);
        const s = await page.eval(`({ error: document.getElementById('errorMsg').textContent,
            expected: t('login.sessionExpired'), search: window.location.search })`);
        assert.strictEqual(s.error, s.expected);
        const params = new URLSearchParams(s.search);
        assert.strictEqual(params.get('reason'), null);
        assert.strictEqual(params.get('next'), '/pipeline');
    });
});

suite('登录页：不带 reason', '/__test__/core/login-two-factor.html?stub=ok', ({ test }) => {
    test('普通打开不显示过期提示', async page => {
        await page.waitFor(`window.__requests.length > 0`);
        assert.strictEqual(await page.eval(`document.getElementById('errorMsg').textContent`), '');
    });
});
