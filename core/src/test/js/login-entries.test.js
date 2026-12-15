'use strict';
/**
 * 登录页的外部登录入口（OIDC 身份源，以及企业版的飞书、企业微信、钉钉）由核心 login.js 统一渲染：
 * - 按 GET /api/auth/login-entries 的顺序，在登录按钮下方插入「或」分隔线和竖排通栏按钮（#ssoLoginBox）；
 * - label 是管理员填的显示名，按纯文本显示；labelKey 按多语言文案显示；
 * - 只接受站内的 /api/auth/<方式>/login 或 /api/auth/oidc/<标识>/login，站外地址、javascript: 等不渲染；
 * - 列表为空或接口出错时什么都不插，登录页保持原样。
 * fixture：fixtures/login-entries.html（真实的 i18n.js、login.js、style.css）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const waitBox = `(async () => {
    for (let i = 0; i < 100 && !document.getElementById('ssoLoginBox'); i++) await new Promise(r => setTimeout(r, 10));
    return !!document.getElementById('ssoLoginBox');
})()`;

suite('登录页：外部登录入口', '/__test__/core/login-entries.html?entries=oidc', ({ test }) => {
    test('按返回顺序渲染在登录按钮下方，显示名按纯文本显示', async page => {
        assert.strictEqual(await page.eval(waitBox), true);
        const r = await page.eval(`(() => {
            const btn = document.querySelector('#loginForm .btn-login');
            const box = document.getElementById('ssoLoginBox');
            const links = Array.from(box.querySelectorAll('a.btn-sso-login'));
            return {
                inForm: document.getElementById('loginForm').contains(box),
                afterButton: !!(btn.compareDocumentPosition(box) & Node.DOCUMENT_POSITION_FOLLOWING),
                divider: !!box.querySelector('.sso-divider [data-i18n="login.or"]'),
                ids: links.map(a => a.getAttribute('data-sso-provider')),
                hrefs: links.map(a => a.getAttribute('href')),
                firstText: links[0].textContent.trim(),
                firstHasTag: !!links[0].querySelector('b'),
                secondKey: links[1].querySelector('[data-i18n]') && links[1].querySelector('[data-i18n]').getAttribute('data-i18n'),
                secondText: links[1].textContent.trim(),
                icon: !!links[0].querySelector('svg'),
                display: getComputedStyle(links[0]).display
            };
        })()`);
        assert.deepStrictEqual(r, {
            inForm: true,
            afterButton: true,
            divider: true,
            ids: ['oidc:kc', 'feishu'],
            hrefs: ['/api/auth/oidc/kc/login', '/api/auth/feishu/login'],
            firstText: '<b>公司</b>统一登录',
            firstHasTag: false,
            secondKey: 'login.cardTitle',
            secondText: '登录',
            icon: true,
            display: 'flex'
        });
    });

    test('重复渲染只保留一份入口', async page => {
        assert.strictEqual(await page.eval(waitBox), true);
        const n = await page.eval(`(async () => {
            await window.renderLoginEntries();
            await window.renderLoginEntries();
            return document.querySelectorAll('#ssoLoginBox').length;
        })()`);
        assert.strictEqual(n, 1);
    });
});

suite('登录页：外部登录入口地址校验', '/__test__/core/login-entries.html?entries=bad', ({ test }) => {
    test('只渲染站内的登录地址', async page => {
        assert.strictEqual(await page.eval(waitBox), true);
        const ids = await page.eval(`Array.from(document.querySelectorAll('#ssoLoginBox a.btn-sso-login')).map(a => a.getAttribute('data-sso-provider'))`);
        assert.deepStrictEqual(ids, ['oidc:ok']);
    });
});

for (const kind of ['none', 'error']) {
    suite('登录页：没有外部登录入口（' + kind + '）', '/__test__/core/login-entries.html?entries=' + kind, ({ test }) => {
        test('什么都不插', async page => {
            await page.waitFor(`window.__requests.includes('/api/auth/login-entries')`);
            await page.eval(`new Promise(r => setTimeout(r, 80))`);
            assert.strictEqual(await page.eval(`!!document.getElementById('ssoLoginBox')`), false);
        });
    });
}
