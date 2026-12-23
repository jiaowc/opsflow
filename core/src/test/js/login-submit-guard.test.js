'use strict';
/**
 * 登录页：登录请求进行中时再提交（连点「登录」、连按回车）不重复发请求，按钮禁用；请求结束后恢复。
 * fixture：fixtures/login-two-factor.html（真实的 i18n.js、login.js，/api/auth/login 一直挂起）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const loginRequests = page => page.eval(`window.__requests.filter(u => u === '/api/auth/login').length`);

suite('登录页：防重复提交', '/__test__/core/login-two-factor.html', ({ test }) => {
    test('连续提交两次：只发一次登录请求，登录按钮禁用', async page => {
        await page.eval(`(() => {
            document.getElementById('username').value = 'alice';
            document.getElementById('password').value = 'not-a-real-password';
            const form = document.getElementById('loginForm');
            form.requestSubmit();
            form.dispatchEvent(new Event('submit', { cancelable: true }));
            return true;
        })()`);
        await page.waitFor(`window.__requests.includes('/api/auth/login')`);
        assert.strictEqual(await loginRequests(page), 1);
        assert.strictEqual(await page.eval(`document.querySelector('#loginForm .btn-login').disabled`), true);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('登录失败后按钮恢复，可以再次提交', async page => {
        await page.eval(`(() => {
            window.fetch = (url) => {
                window.__requests.push(String(url));
                return Promise.resolve(new Response(JSON.stringify({ success: false, message: '用户名或密码错误' })));
            };
            document.getElementById('username').value = 'alice';
            document.getElementById('password').value = 'not-a-real-password';
            document.getElementById('loginForm').requestSubmit();
            return true;
        })()`);
        await page.waitFor(`document.getElementById('errorMsg').textContent === '用户名或密码错误'`);
        assert.strictEqual(await page.eval(`document.querySelector('#loginForm .btn-login').disabled`), false);
        await page.eval(`(document.getElementById('loginForm').requestSubmit(), true)`);
        await page.waitFor(`window.__requests.filter(u => u === '/api/auth/login').length === 2`);
        assert.deepStrictEqual(page.errors(), []);
    });
});
