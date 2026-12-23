'use strict';
/**
 * LDAP「首次登录默认角色」选了含「全部权限 *」的角色：下拉框下方红字提示，保存前再确认一次（UE-20）。
 * fixture：fixtures/ldap-default-role.html（真实的 i18n、core.js、utils.js、ui.js、modules/ldap.js，fetch 换成桩）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const ROLES = [
    { id: 1, code: 'ADMIN', name: '管理员', grantable: true, permissions: [{ id: 1, code: '*' }] },
    { id: 4, code: 'VIEWER', name: '只读用户', grantable: true, permissions: [{ id: 30, code: 'pipeline:view' }] },
    { id: 5, code: 'OPS', name: '运维', grantable: false, permissions: [{ id: 21, code: 'user:manage' }] }
];

/** 换掉 fetch：角色列表返回假数据，PUT 记录请求体；确认框按 answer 回答并记录文案 */
async function setUp(page, answer) {
    await page.eval(`(() => {
        window.__requests = [];
        window.__confirms = [];
        window.confirmDialog = async message => { window.__confirms.push(message); return ${JSON.stringify(answer !== false)}; };
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            if (method !== 'GET') {
                const body = opts.body ? JSON.parse(opts.body) : null;
                window.__requests.push({ url, method, body });
                return Promise.resolve(new Response(JSON.stringify(Object.assign({}, body, { hasBindPassword: false }))));
            }
            if (url === '/api/role/list') return Promise.resolve(new Response(JSON.stringify(${JSON.stringify(ROLES)})));
            return Promise.resolve(new Response('{}', { status: 404 }));
        };
        return true;
    })()`);
}

/** 选一个默认角色（和用户在下拉框里选一样触发 change），返回下拉框附近显示出来的提示文字 */
async function choose(page, code) {
    return page.eval(`(async () => {
        await loadLdapRoles('');
        const select = document.getElementById('ldapDefaultRole');
        select.value = ${JSON.stringify(code)};
        select.dispatchEvent(new Event('change', { bubbles: true }));
        const warning = document.getElementById('ldapDefaultRoleWarning');
        return warning && !warning.hidden ? warning.textContent : '';
    })()`);
}

suite('LDAP 默认角色：选了含 * 的角色', '/__test__/core/ldap-default-role.html', ({ test }) => {
    test('选管理员（含 *）显示提示，选只读用户不显示', async page => {
        await setUp(page);
        assert.match(await choose(page, 'ADMIN'), /全部权限/);
        assert.strictEqual(await choose(page, 'VIEWER'), '');
    });

    test('保存含 * 的默认角色前先确认，取消时不发请求', async page => {
        await setUp(page, false);
        await choose(page, 'ADMIN');
        await page.eval(`saveLdapConfig()`);
        const r = await page.eval(`({ confirms: window.__confirms, requests: window.__requests })`);
        assert.strictEqual(r.confirms.length, 1);
        assert.match(r.confirms[0], /全部权限/);
        assert.deepStrictEqual(r.requests, []);
    });

    test('确认后照常保存', async page => {
        await setUp(page, true);
        await choose(page, 'ADMIN');
        await page.eval(`saveLdapConfig()`);
        const r = await page.eval(`window.__requests`);
        assert.strictEqual(r.length, 1);
        assert.strictEqual(r[0].body.defaultRole, 'ADMIN');
    });

    test('对照：默认角色不含 * 时保存不弹确认', async page => {
        await setUp(page, true);
        await choose(page, 'VIEWER');
        await page.eval(`saveLdapConfig()`);
        const r = await page.eval(`({ confirms: window.__confirms, requests: window.__requests })`);
        assert.deepStrictEqual(r.confirms, []);
        assert.strictEqual(r.requests.length, 1);
    });

    test('自己不能授予的角色（grantable=false）在下拉框里禁用', async page => {
        await setUp(page);
        await page.eval(`loadLdapRoles('')`);
        const opt = await page.eval(`(() => {
            const o = document.querySelector('#ldapDefaultRole option[value="OPS"]');
            return { disabled: o.disabled, title: o.getAttribute('title') || '' };
        })()`);
        assert.strictEqual(opt.disabled, true);
        assert.ok(opt.title.length > 0);
    });
});
