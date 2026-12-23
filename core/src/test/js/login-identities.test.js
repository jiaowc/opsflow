'use strict';
/**
 * 右上角用户菜单「登录方式」：列出可自助绑定的外部登录方式（目前是 OIDC 身份源）。
 * - 没有可绑定的登录方式时菜单项隐藏；
 * - 绑定前再输一次当前密码，成功后整页跳到身份提供方；失败时提示原因、留在弹窗；
 * - 解绑前确认；绑定回来后（?identity_bind=）按结果提示。
 * fixture：fixtures/oidc.html（真实的 core.js、utils.js、ui.js、modules/login-identities.js，fetch 换成桩）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const LIST = [
    { provider: 'oidc:kc', label: '<i>公司</i>统一登录', bound: false },
    { provider: 'oidc:azure', label: 'Azure AD', bound: true }
];

async function setUp(page, opts) {
    const o = Object.assign({ list: LIST, confirm: true, bind: { status: 200, body: { success: true, redirect: '/api/auth/oidc/kc/login' } } }, opts || {});
    await page.eval(`(() => {
        window.__requests = [];
        window.__confirms = [];
        window.__navigated = [];
        window.__notified = [];
        window.notify = (message, type) => { window.__notified.push({ message, type }); };
        window.loginIdentitiesNavigate = url => { window.__navigated.push(url); };
        window.confirmDialog = async message => { window.__confirms.push(message); return ${JSON.stringify(o.confirm)}; };
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            const body = opts && opts.body ? JSON.parse(opts.body) : null;
            if (method !== 'GET') window.__requests.push({ url, method, body });
            if (url === '/api/auth/identities' && method === 'GET') return Promise.resolve(new Response(JSON.stringify(${JSON.stringify(o.list)})));
            if (url.endsWith('/bind')) return Promise.resolve(new Response(JSON.stringify(${JSON.stringify(o.bind.body)}), { status: ${o.bind.status} }));
            if (method === 'DELETE') return Promise.resolve(new Response(JSON.stringify({ success: true })));
            return Promise.resolve(new Response('{}', { status: 404 }));
        };
        return true;
    })()`);
}

suite('用户菜单：登录方式', '/__test__/core/oidc.html', ({ test }) => {
    test('没有可绑定的登录方式时菜单项隐藏，有时显示', async page => {
        await setUp(page, { list: [] });
        assert.strictEqual(await page.eval(`(async () => { await refreshLoginIdentitiesMenuItem(); return document.getElementById('loginIdentitiesMenuItem').hidden; })()`), true);
        await setUp(page);
        assert.strictEqual(await page.eval(`(async () => { await refreshLoginIdentitiesMenuItem(); return document.getElementById('loginIdentitiesMenuItem').hidden; })()`), false);
    });

    test('弹窗列出每种登录方式和绑定状态，显示名按文本显示', async page => {
        await setUp(page);
        const rows = await page.eval(`(async () => {
            await openLoginIdentitiesModal();
            return Array.from(document.querySelectorAll('.login-identity-row')).map(r => ({
                provider: r.getAttribute('data-provider'),
                text: r.textContent.replace(/\\s+/g, ' ').trim(),
                hasTag: !!r.querySelector('i'),
                action: r.querySelector('button[data-action]') && r.querySelector('button[data-action]').getAttribute('data-action')
            }));
        })()`);
        assert.strictEqual(rows.length, 2);
        assert.ok(rows[0].text.includes('<i>公司</i>统一登录') && rows[0].text.includes('未绑定'), rows[0].text);
        assert.strictEqual(rows[0].hasTag, false);
        assert.strictEqual(rows[0].action, 'bind');
        assert.ok(rows[1].text.includes('已绑定'), rows[1].text);
        assert.strictEqual(rows[1].action, 'unbind');
    });

    test('绑定：先输当前密码，成功后整页跳到身份提供方', async page => {
        await setUp(page);
        const r = await page.eval(`(async () => {
            await openLoginIdentitiesModal();
            document.querySelector('.login-identity-row[data-provider="oidc:kc"] button[data-action=bind]').click();
            const input = document.querySelector('.login-identity-row[data-provider="oidc:kc"] input[type=password]');
            const shown = !!input;
            input.value = 'Secret#123';
            await submitLoginIdentityBind('oidc:kc');
            return { shown, req: window.__requests[0], navigated: window.__navigated };
        })()`);
        assert.strictEqual(r.shown, true);
        assert.strictEqual(r.req.url, '/api/auth/identities/oidc%3Akc/bind');
        assert.deepStrictEqual(r.req.body, { password: 'Secret#123' });
        assert.deepStrictEqual(r.navigated, ['/api/auth/oidc/kc/login']);
    });

    test('绑定失败（密码不正确）时在弹窗里提示，不跳转', async page => {
        await setUp(page, { bind: { status: 400, body: { message: '密码不正确' } } });
        const r = await page.eval(`(async () => {
            await openLoginIdentitiesModal();
            document.querySelector('.login-identity-row[data-provider="oidc:kc"] button[data-action=bind]').click();
            document.querySelector('.login-identity-row[data-provider="oidc:kc"] input[type=password]').value = 'x';
            await submitLoginIdentityBind('oidc:kc');
            const err = document.querySelector('.login-identity-row[data-provider="oidc:kc"] .login-identity-error');
            return { error: err && err.textContent, navigated: window.__navigated };
        })()`);
        assert.strictEqual(r.error, '密码不正确');
        assert.deepStrictEqual(r.navigated, []);
    });

    test('没输密码时不发请求', async page => {
        await setUp(page);
        const reqs = await page.eval(`(async () => {
            await openLoginIdentitiesModal();
            document.querySelector('.login-identity-row[data-provider="oidc:kc"] button[data-action=bind]').click();
            await submitLoginIdentityBind('oidc:kc');
            return window.__requests;
        })()`);
        assert.deepStrictEqual(reqs, []);
    });

    test('解绑前确认，确认后发 DELETE 并刷新列表', async page => {
        await setUp(page);
        const r = await page.eval(`(async () => {
            await openLoginIdentitiesModal();
            await unbindLoginIdentity('oidc:azure');
            return { confirms: window.__confirms, reqs: window.__requests.map(x => x.method + ' ' + x.url) };
        })()`);
        assert.match(r.confirms[0], /Azure AD/);
        assert.deepStrictEqual(r.reqs, ['DELETE /api/auth/identities/oidc%3Aazure']);
    });

    test('绑定回来后按结果提示', async page => {
        await setUp(page);
        const n = await page.eval(`(() => {
            handleIdentityBindResult('?identity_bind=bound');
            handleIdentityBindResult('?identity_bind=taken');
            handleIdentityBindResult('?identity_bind=expired');
            handleIdentityBindResult('?other=1');
            return window.__notified;
        })()`);
        assert.strictEqual(n.length, 3);
        assert.match(n[0].message, /已绑定/);
        assert.strictEqual(n[0].type, 'success');
        assert.match(n[1].message, /已绑定到其他用户/);
        assert.match(n[2].message, /超时/);
    });
});

suite('退出登录：OIDC 身份提供方登出', '/__test__/core/oidc.html', ({ test }) => {
    async function logoutWith(page, body) {
        return page.eval(`(async () => {
            window.__went = [];
            window.navigateAfterLogout = url => { window.__went.push(url); };
            window.fetch = () => Promise.resolve(new Response(JSON.stringify(${JSON.stringify(body)})));
            await logout();
            return window.__went;
        })()`);
    }

    test('返回了 http(s) 登出地址时跳过去', async page => {
        assert.deepStrictEqual(await logoutWith(page, { success: true, redirect: 'https://sso.example.com/logout?x=1' }),
            ['https://sso.example.com/logout?x=1']);
    });

    test('没有或不是 http(s) 地址时回登录页', async page => {
        assert.deepStrictEqual(await logoutWith(page, { success: true }), ['/index.html']);
        assert.deepStrictEqual(await logoutWith(page, { success: true, redirect: 'javascript:alert(1)' }), ['/index.html']);
    });
});
