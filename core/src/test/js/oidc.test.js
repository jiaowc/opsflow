'use strict';
/**
 * 「登录方式 → OIDC」页签：身份源列表、添加 / 编辑弹窗（回调地址按标识自动建议、Client Secret 留空表示不修改）、
 * 测试连接（用表单里的值，不保存）、删除前确认。
 * fixture：fixtures/oidc.html（真实的 i18n、core.js、utils.js、ui.js、modules/oidc.js，fetch 换成桩）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const PROVIDERS = [
    { id: 1, code: 'kc', name: '<b>公司</b>统一登录', enabled: true, issuer: 'https://sso.example.com/realms/corp',
        clientId: 'opsflow', clientSecret: '******', hasClientSecret: true, redirectUri: 'https://ops.example.com/api/auth/oidc/kc/callback',
        discovery: true, clientAuthMethod: 'client_secret_basic', scopes: 'openid profile email', sortOrder: 0,
        usernameClaim: 'preferred_username', nameClaim: 'name', emailClaim: 'email', autoCreateUser: true, autoCreateRole: 'VIEWER',
        linkByEmail: false, rpLogout: false, useUserInfo: false, allowHs256: false, skipTlsVerify: false },
    { id: 2, code: 'azure', name: 'Azure AD', enabled: false, issuer: '', clientId: '', clientSecret: '', hasClientSecret: false,
        redirectUri: '', discovery: true, autoCreateUser: false }
];

async function setUp(page, opts) {
    const o = Object.assign({ providers: PROVIDERS, confirm: true, testResult: { success: true, message: '发现文档正常' } }, opts || {});
    await page.eval(`(() => {
        window.__requests = [];
        window.__confirms = [];
        window.confirmDialog = async message => { window.__confirms.push(message); return ${JSON.stringify(o.confirm)}; };
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            const body = opts && opts.body ? JSON.parse(opts.body) : null;
            if (method !== 'GET') window.__requests.push({ url, method, body });
            if (url === '/api/system/login-providers' && method === 'GET') return Promise.resolve(new Response(JSON.stringify(${JSON.stringify(o.providers)})));
            if (url === '/api/system/login-providers/test') return Promise.resolve(new Response(JSON.stringify(${JSON.stringify(o.testResult)})));
            if (url === '/api/role/list') return Promise.resolve(new Response(JSON.stringify([
                { id: 4, code: 'VIEWER', name: '只读用户', grantable: true, permissions: [] },
                { id: 3, code: 'DEVELOPER', name: '开发者', grantable: true, permissions: [] }])));
            if (method !== 'GET') return Promise.resolve(new Response(JSON.stringify(Object.assign({ id: 9 }, body))));
            return Promise.resolve(new Response('{}', { status: 404 }));
        };
        return true;
    })()`);
}

suite('OIDC 页签：身份源列表', '/__test__/core/oidc.html', ({ test }) => {
    test('列出身份源：显示名按文本显示，带标识、Issuer 和启用状态', async page => {
        await setUp(page);
        const r = await page.eval(`(async () => {
            await loadOidcProviders();
            const rows = Array.from(document.querySelectorAll('#oidcProviderList tr[data-provider-id]'));
            return rows.map(tr => ({
                id: tr.getAttribute('data-provider-id'),
                text: tr.textContent.replace(/\\s+/g, ' ').trim(),
                hasTag: !!tr.querySelector('b')
            }));
        })()`);
        assert.strictEqual(r.length, 2);
        assert.ok(r[0].text.includes('<b>公司</b>统一登录'), r[0].text);
        assert.ok(r[0].text.includes('kc') && r[0].text.includes('https://sso.example.com/realms/corp'), r[0].text);
        assert.ok(r[0].text.includes('已启用'), r[0].text);
        assert.ok(r[1].text.includes('已停用'), r[1].text);
        assert.strictEqual(r[0].hasTag, false);
    });

    test('没有身份源时给出下一步提示', async page => {
        await setUp(page, { providers: [] });
        const text = await page.eval(`(async () => { await loadOidcProviders(); return document.getElementById('oidcProviderList').textContent; })()`);
        assert.match(text, /还没有 OIDC 身份源/);
    });
});

suite('OIDC 页签：添加身份源', '/__test__/core/oidc.html', ({ test }) => {
    test('回调地址按标识自动建议，手改过后不再覆盖', async page => {
        await setUp(page);
        const r = await page.eval(`(async () => {
            await showOidcProviderModal();
            const form = document.getElementById('oidcProviderForm');
            const code = form.querySelector('[name=code]');
            const redirect = form.querySelector('[name=redirectUri]');
            code.value = 'kc';
            code.dispatchEvent(new Event('input', { bubbles: true }));
            const suggested = redirect.value;
            redirect.value = 'https://custom.example.com/cb';
            redirect.dispatchEvent(new Event('input', { bubbles: true }));
            code.value = 'kc2';
            code.dispatchEvent(new Event('input', { bubbles: true }));
            return { suggested, after: redirect.value, origin: location.origin };
        })()`);
        assert.strictEqual(r.suggested, r.origin + '/api/auth/oidc/kc/callback');
        assert.strictEqual(r.after, 'https://custom.example.com/cb');
    });

    test('保存发 POST，布尔项按勾选传，默认使用发现文档', async page => {
        await setUp(page);
        const req = await page.eval(`(async () => {
            await showOidcProviderModal();
            const form = document.getElementById('oidcProviderForm');
            const set = (n, v) => { form.querySelector('[name=' + n + ']').value = v; };
            set('code', 'kc'); set('name', '公司统一登录'); set('issuer', 'https://sso.example.com/realms/corp');
            set('clientId', 'opsflow'); set('clientSecret', 's3cret');
            form.querySelector('[name=code]').dispatchEvent(new Event('input', { bubbles: true }));
            form.querySelector('[name=enabled]').checked = true;
            await confirmModal();
            return window.__requests[0];
        })()`);
        assert.strictEqual(req.url, '/api/system/login-providers');
        assert.strictEqual(req.method, 'POST');
        assert.strictEqual(req.body.code, 'kc');
        assert.strictEqual(req.body.enabled, true);
        assert.strictEqual(req.body.discovery, true);
        assert.strictEqual(req.body.autoCreateUser, false);
        assert.strictEqual(req.body.clientSecret, 's3cret');
        assert.ok(req.body.redirectUri.endsWith('/api/auth/oidc/kc/callback'), req.body.redirectUri);
    });
});

suite('OIDC 页签：编辑与测试连接', '/__test__/core/oidc.html', ({ test }) => {
    test('编辑：标识只读，Client Secret 留空表示不修改，保存发 PUT', async page => {
        await setUp(page);
        const r = await page.eval(`(async () => {
            await loadOidcProviders();
            await showOidcProviderModal(1);
            const form = document.getElementById('oidcProviderForm');
            const code = form.querySelector('[name=code]');
            const secret = form.querySelector('[name=clientSecret]');
            const state = { codeReadOnly: code.readOnly, secretValue: secret.value, secretPlaceholder: secret.placeholder,
                name: form.querySelector('[name=name]').value, autoCreate: form.querySelector('[name=autoCreateUser]').checked };
            await confirmModal();
            state.req = window.__requests[0];
            return state;
        })()`);
        assert.strictEqual(r.codeReadOnly, true);
        assert.strictEqual(r.secretValue, '');
        assert.match(r.secretPlaceholder, /留空表示不修改/);
        assert.strictEqual(r.name, '<b>公司</b>统一登录');
        assert.strictEqual(r.autoCreate, true);
        assert.strictEqual(r.req.url, '/api/system/login-providers/1');
        assert.strictEqual(r.req.method, 'PUT');
        assert.strictEqual(r.req.body.clientSecret, '');
    });

    test('测试连接用表单里的值（带 id），结果显示在弹窗里，不保存', async page => {
        await setUp(page, { testResult: { success: false, message: '读取发现文档失败：超时' } });
        const r = await page.eval(`(async () => {
            await loadOidcProviders();
            await showOidcProviderModal(1);
            await testOidcProvider();
            const box = document.getElementById('oidcTestResult');
            return { req: window.__requests[0], text: box.textContent, shown: !box.hidden, count: window.__requests.length };
        })()`);
        assert.strictEqual(r.req.url, '/api/system/login-providers/test');
        assert.strictEqual(r.req.body.id, 1);
        assert.strictEqual(r.req.body.issuer, 'https://sso.example.com/realms/corp');
        assert.strictEqual(r.count, 1);
        assert.strictEqual(r.shown, true);
        assert.match(r.text, /读取发现文档失败：超时/);
    });

    test('删除前确认，确认后发 DELETE；取消不发', async page => {
        await setUp(page, { confirm: false });
        let reqs = await page.eval(`(async () => { await loadOidcProviders(); await deleteOidcProvider(1); return window.__requests; })()`);
        assert.deepStrictEqual(reqs, []);
        const confirms = await page.eval(`window.__confirms`);
        assert.match(confirms[0], /公司/);
        await setUp(page, { confirm: true });
        reqs = await page.eval(`(async () => { await deleteOidcProvider(1); return window.__requests; })()`);
        assert.deepStrictEqual(reqs.map(x => x.method + ' ' + x.url), ['DELETE /api/system/login-providers/1']);
    });
});
