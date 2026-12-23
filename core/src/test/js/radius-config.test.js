'use strict';
/**
 * 登录方式 → RADIUS 页签：
 * - 读配置回显：多台服务器各一行，共享密钥不回显，只显示「已设置」；
 * - 加 / 删服务器，最多 5 台；
 * - 保存只提交新填的共享密钥（留空表示沿用），PUT /api/system/radius；
 * - 打开「允许响应不带 Message-Authenticator」时红字提示，启用状态下保存前再确认；
 * - 测试连接逐台显示结果，测试密码用完清空。
 * fixture：fixtures/radius-config.html。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const CONFIG = {
    enabled: true, timeoutMs: 3000, retries: 1, nasIdentifier: 'opsflow', nasIpAddress: '',
    autoCreateUser: true, defaultRole: 'VIEWER', allowMissingMessageAuthenticator: false, skipPlatformTwoFactor: false,
    servers: [
        { host: 'r1.example.com', port: 1812, hasSharedSecret: true, sharedSecret: '******' },
        { host: 'r2.example.com', port: 1813, hasSharedSecret: true, sharedSecret: '******' }
    ]
};

async function stub(page, opts) {
    const o = opts || {};
    await page.eval(`(() => {
        window.__writes = [];
        window.__toasts = [];
        window.__confirms = [];
        window.notify = (m) => { window.__toasts.push(String(m)); };
        window.confirmDialog = (m) => { window.__confirms.push(String(m)); return Promise.resolve(${o.confirm === false ? 'false' : 'true'}); };
        window.fillRoleCodeSelect = (select, selected) => {
            select.innerHTML = '<option value="">不分配角色</option><option value="VIEWER">只读</option><option value="ADMIN">管理员</option>';
            select.value = selected || '';
            return Promise.resolve(new Set(['ADMIN']));
        };
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            if (url === '/api/system/radius' && method === 'GET') {
                return Promise.resolve(new Response(JSON.stringify(${JSON.stringify(o.config || CONFIG)})));
            }
            if (method !== 'GET') {
                window.__writes.push({ method, url, body: JSON.parse(opts.body) });
                const reply = url.endsWith('/test') ? ${JSON.stringify(o.testReply || { success: true, message: 'ok', servers: [] })} : ${JSON.stringify(CONFIG)};
                return Promise.resolve(new Response(JSON.stringify(reply)));
            }
            return new Promise(() => {});
        };
        return true;
    })()`);
}

const load = page => page.eval(`(async () => { await loadRadiusPage(); return true; })()`);
const rows = page => page.eval(`Array.from(document.querySelectorAll('#radius-config .radius-server-row')).map(r => ({
    host: r.querySelector('[name="host"]').value, port: r.querySelector('[name="port"]').value,
    secret: r.querySelector('[name="sharedSecret"]').value, placeholder: r.querySelector('[name="sharedSecret"]').placeholder }))`);

suite('登录方式：RADIUS', '/__test__/core/radius-config.html', ({ test }) => {
    test('回显配置：每台服务器一行，共享密钥不回显', async page => {
        await stub(page);
        await load(page);
        const r = await rows(page);
        assert.strictEqual(r.length, 2);
        assert.deepStrictEqual(r.map(x => [x.host, x.port, x.secret]), [['r1.example.com', '1812', ''], ['r2.example.com', '1813', '']]);
        assert.ok(r[0].placeholder.includes('已设置'), r[0].placeholder);
        assert.strictEqual(await page.eval(`document.querySelector('#radiusConfigForm [name="enabled"]').checked`), true);
        assert.strictEqual(await page.eval(`document.querySelector('#radiusConfigForm [name="autoCreateUser"]').checked`), true);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('加删服务器：最多 5 台，到上限后「添加」按钮禁用', async page => {
        await stub(page);
        await load(page);
        await page.eval(`(() => { for (let i = 0; i < 5; i++) document.getElementById('radiusAddServer').click(); return true; })()`);
        assert.strictEqual((await rows(page)).length, 5);
        assert.strictEqual(await page.eval(`document.getElementById('radiusAddServer').disabled`), true);
        await page.eval(`document.querySelector('#radius-config .radius-server-row .radius-server-remove').click()`);
        const r = await rows(page);
        assert.strictEqual(r.length, 4);
        assert.strictEqual(r[0].host, 'r2.example.com');
        assert.strictEqual(await page.eval(`document.getElementById('radiusAddServer').disabled`), false);
    });

    test('保存：只提交新填的共享密钥，端口转数字', async page => {
        await stub(page);
        await load(page);
        await page.eval(`(async () => {
            const rows = document.querySelectorAll('#radius-config .radius-server-row');
            rows[1].querySelector('[name="sharedSecret"]').value = 'new-secret-0123456789';
            await saveRadiusConfig(new Event('submit', { cancelable: true }));
            return true;
        })()`);
        const w = await page.eval('window.__writes');
        assert.strictEqual(w.length, 1);
        assert.strictEqual(w[0].method, 'PUT');
        assert.strictEqual(w[0].url, '/api/system/radius');
        assert.deepStrictEqual(w[0].body.servers, [
            { host: 'r1.example.com', port: 1812 },
            { host: 'r2.example.com', port: 1813, sharedSecret: 'new-secret-0123456789' }
        ]);
        assert.strictEqual(w[0].body.autoCreateUser, true);
        assert.strictEqual(w[0].body.defaultRole, 'VIEWER');
    });

    test('兼容开关：勾选后红字提示；启用状态下保存要确认，取消则不提交', async page => {
        await stub(page, { confirm: false });
        await load(page);
        const visible = await page.eval(`(() => {
            const box = document.querySelector('#radiusConfigForm [name="allowMissingMessageAuthenticator"]');
            box.checked = true;
            box.dispatchEvent(new Event('change'));
            const warn = document.getElementById('radiusMaWarning');
            return !!warn && warn.style.display !== 'none';
        })()`);
        assert.strictEqual(visible, true);
        await page.eval(`(async () => { await saveRadiusConfig(new Event('submit', { cancelable: true })); return true; })()`);
        assert.strictEqual((await page.eval('window.__confirms')).length, 1);
        assert.deepStrictEqual(await page.eval('window.__writes'), []);
    });

    test('测试连接：逐台显示结果，测试密码用完清空', async page => {
        await stub(page, { testReply: { success: false, message: '1 台通过，1 台超时', servers: [
            { server: 'r1.example.com:1812', outcome: 'ACCEPT', message: '认证通过', elapsedMs: 12 },
            { server: 'r2.example.com:1813', outcome: 'TIMEOUT', message: '3000 毫秒内没有响应', elapsedMs: 3001 }
        ] } });
        await load(page);
        const text = await page.eval(`(async () => {
            document.getElementById('radiusTestUsername').value = 'rita';
            document.getElementById('radiusTestPassword').value = 'rita-pass';
            await testRadiusConnection(document.getElementById('radiusTestBtn'));
            return document.getElementById('radiusTestResult').textContent;
        })()`);
        const w = await page.eval('window.__writes');
        assert.strictEqual(w[0].url, '/api/system/radius/test');
        assert.strictEqual(w[0].body.testUsername, 'rita');
        assert.strictEqual(w[0].body.testPassword, 'rita-pass');
        assert.ok(text.includes('r1.example.com:1812') && text.includes('r2.example.com:1813'), text);
        assert.ok(text.includes('3000 毫秒内没有响应'), text);
        assert.strictEqual(await page.eval(`document.getElementById('radiusTestPassword').value`), '');
    });

    test('超时最小 2000：输入框下限 2000；库里是更小的旧值时提示已按 2000 生效', async page => {
        await stub(page, { config: Object.assign({}, CONFIG, { timeoutMs: 2000, storedTimeoutMs: 1000 }) });
        await load(page);
        const r = await page.eval(`(() => {
            const input = document.querySelector('#radiusConfigForm [name="timeoutMs"]');
            const hint = document.getElementById('radiusTimeoutRaised');
            return { min: input.min, value: input.value, hint: hint && hint.style.display !== 'none' ? hint.textContent : null };
        })()`);
        assert.strictEqual(r.min, '2000');
        assert.strictEqual(r.value, '2000');
        assert.ok(r.hint && r.hint.includes('1000') && r.hint.includes('2000'), String(r.hint));

        await stub(page);
        await load(page);
        assert.strictEqual(await page.eval(`(() => { const h = document.getElementById('radiusTimeoutRaised'); return !h || h.style.display === 'none'; })()`), true);
    });

    test('服务器结果里的文字按文本显示，不当 HTML', async page => {
        await stub(page, { testReply: { success: false, message: '<b>x</b>', servers: [
            { server: '<img src=x onerror=window.__xss=1>', outcome: 'ERROR', message: '<i>y</i>', elapsedMs: 1 }] } });
        await load(page);
        await page.eval(`(async () => {
            document.getElementById('radiusTestUsername').value = 'rita';
            document.getElementById('radiusTestPassword').value = 'p';
            await testRadiusConnection(document.getElementById('radiusTestBtn'));
            return true;
        })()`);
        assert.strictEqual(await page.eval('window.__xss || null'), null);
        assert.strictEqual(await page.eval(`document.querySelectorAll('#radiusTestResult img, #radiusTestResult b').length`), 0);
    });
});
