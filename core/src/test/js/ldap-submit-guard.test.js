'use strict';
/**
 * LDAP 配置页：「测试连接」「保存」请求进行中时再点不重复发请求；测试连接的按钮禁用，结束后恢复。
 * fixture：fixtures/ldap-default-role.html（真实的 i18n、core.js、utils.js、ui.js、modules/ldap.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 写请求挂起，window.__releaseWrites() 后返回；notify 换成空函数 */
async function stub(page) {
    await page.eval(`(() => {
        window.__writes = [];
        window.__held = [];
        window.__releaseWrites = () => { window.__held.splice(0).forEach(fn => fn()); return true; };
        window.notify = () => {};
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            if (method === 'GET') return new Promise(() => {});
            window.__writes.push(method + ' ' + url);
            return new Promise(resolve => { window.__held.push(() => resolve(new Response('{"success":true}', { status: 200 }))); });
        };
        return true;
    })()`);
}

const settle = page => page.eval(`new Promise(r => setTimeout(() => r(true), 50))`);

suite('LDAP 配置：防重复提交', '/__test__/core/ldap-default-role.html', ({ test }) => {
    test('「测试连接」连点两次：只发一次请求，按钮禁用，结束后恢复', async page => {
        await stub(page);
        await page.eval(`(() => {
            document.body.insertAdjacentHTML('beforeend', '<button type="button" id="ldapTestBtn" onclick="testLdapConnection(this)">测试连接</button>');
            return true;
        })()`);
        await page.click('#ldapTestBtn');
        await page.click('#ldapTestBtn');
        await settle(page);
        assert.deepStrictEqual(await page.eval('window.__writes'), ['POST /api/ldap/test']);
        assert.strictEqual(await page.eval(`document.getElementById('ldapTestBtn').disabled`), true);
        await page.eval('window.__releaseWrites()');
        await page.waitFor(`!document.getElementById('ldapTestBtn').disabled`);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('「保存」连续提交两次：只发一次请求，两次提交都阻止了表单默认提交', async page => {
        await stub(page);
        const prevented = await page.eval(`(async () => {
            const a = new Event('submit', { cancelable: true });
            const b = new Event('submit', { cancelable: true });
            saveLdapConfig(a);
            saveLdapConfig(b);
            await new Promise(r => setTimeout(r, 50));
            return [a.defaultPrevented, b.defaultPrevented];
        })()`);
        assert.deepStrictEqual(prevented, [true, true]);
        assert.deepStrictEqual(await page.eval('window.__writes'), ['PUT /api/ldap/config']);
        assert.deepStrictEqual(page.errors(), []);
    });
});
