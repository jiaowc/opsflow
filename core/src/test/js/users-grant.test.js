'use strict';
/**
 * 用户管理：只能授予、管理不超过自己权限范围的角色和权限（BP-01）。
 * fixture：fixtures/users-grant.html（真实的 i18n、core.js、utils.js、ui.js、modules/users.js，fetch 换成按地址返回假数据）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const ROLES = [
    { id: 1, code: 'ADMIN', name: '管理员', grantable: false },
    { id: 2, code: 'DEVELOPER', name: '开发者', grantable: false },
    { id: 4, code: 'VIEWER', name: '只读用户', grantable: true }
];
const PERMISSIONS = [
    { id: 1, code: '*', name: '全部权限' },
    { id: 21, code: 'user:manage', name: '用户管理' },
    { id: 30, code: 'pipeline:view', name: '查看流水线' }
];

/** 换掉 fetch：按地址返回 routes 里的 JSON；记录写请求的地址和请求体 */
async function stubFetch(page, routes, failWith) {
    await page.eval(`(() => {
        const routes = ${JSON.stringify(routes)};
        const failWith = ${JSON.stringify(failWith || null)};
        window.__requests = [];
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            if (method !== 'GET') {
                window.__requests.push({ url, method, body: opts.body ? JSON.parse(opts.body) : null });
                if (failWith) {
                    return Promise.resolve(new Response(JSON.stringify({ message: failWith }), { status: 403 }));
                }
                return Promise.resolve(new Response('{}', { status: 200 }));
            }
            const body = routes[url];
            return Promise.resolve(body === undefined ? new Response('', { status: 404 }) : new Response(JSON.stringify(body)));
        };
        return true;
    })()`);
}

/** 弹窗里某个复选框的状态 */
function checkbox(page, name, value) {
    return page.eval(`(() => {
        const el = document.querySelector('#modalContainer input[name="${name}"][value="${value}"]');
        if (!el) return null;
        const label = el.closest('label');
        return { checked: el.checked, disabled: el.disabled, title: label.getAttribute('title') || '' };
    })()`);
}

suite('用户管理：授予范围', '/__test__/core/users-grant.html', ({ test }) => {
    test('新建用户：不能授予的角色灰掉并有提示，能授予的可选', async page => {
        await stubFetch(page, { '/api/role/list': ROLES });
        await page.eval(`(showAddUserModal(), true)`);
        await page.waitFor(`!!document.querySelector('#modalContainer input[name="roleIds"]')`);
        const admin = await checkbox(page, 'roleIds', 1);
        assert.strictEqual(admin.disabled, true);
        assert.strictEqual(admin.checked, false);
        assert.match(admin.title, /你没有的权限/);
        assert.deepStrictEqual(await checkbox(page, 'roleIds', 4), { checked: false, disabled: false, title: '' });
    });

    test('编辑用户：已有的不能授予的角色保持勾选并禁用，提交时照样带上', async page => {
        await stubFetch(page, {
            '/api/role/list': ROLES,
            '/api/user/7': { id: 7, username: 'dev', status: 1, source: 'local', roleIds: [2] }
        });
        await page.eval(`(editUser(7), true)`);
        await page.waitFor(`!!document.querySelector('#editUserForm input[name="roleIds"]')`);
        const dev = await checkbox(page, 'roleIds', 2);
        assert.strictEqual(dev.checked, true);
        assert.strictEqual(dev.disabled, true);
        await page.click('#modalContainer input[name="roleIds"][value="4"]');
        await page.click('#modalContainer .modal-footer .btn-primary');
        await page.waitFor(`window.__requests.length > 0`);
        const req = await page.eval(`window.__requests[0]`);
        assert.strictEqual(req.url, '/api/user/7');
        assert.deepStrictEqual(req.body.roleIds.slice().sort(), [2, 4]);
    });

    test('角色的权限：自己没有的权限灰掉，持有 * 时都可选', async page => {
        await stubFetch(page, { '/api/permission/list': PERMISSIONS });
        await page.eval(`(currentUser = { authenticated: true, permissions: ['user:manage', 'role:manage'] }, true)`);
        await page.eval(`(showAddRoleModal(), true)`);
        await page.waitFor(`!!document.querySelector('#addRoleForm input[name="permissionIds"]')`);
        assert.strictEqual((await checkbox(page, 'permissionIds', 1)).disabled, true);
        assert.strictEqual((await checkbox(page, 'permissionIds', 30)).disabled, true);
        assert.match((await checkbox(page, 'permissionIds', 30)).title, /你没有这项权限/);
        assert.strictEqual((await checkbox(page, 'permissionIds', 21)).disabled, false);

        await page.eval(`(closeModal(), currentUser = { authenticated: true, permissions: ['*'] }, true)`);
        await page.eval(`(showAddRoleModal(), true)`);
        await page.waitFor(`!!document.querySelector('#addRoleForm input[name="permissionIds"]')`);
        for (const p of PERMISSIONS) {
            assert.strictEqual((await checkbox(page, 'permissionIds', p.id)).disabled, false, p.code);
        }
    });

    test('删除用户被拒：提示里带后端给的原因', async page => {
        const reason = '不能管理权限超出自己范围的账号：缺少「全部权限」权限';
        await stubFetch(page, {}, reason);
        await page.eval(`(window.__notes = [], window.notify = (m) => window.__notes.push(m), window.confirmDialog = () => Promise.resolve(true), deleteUser(1), true)`);
        await page.waitFor(`window.__notes.length > 0`);
        const note = await page.eval(`window.__notes[0]`);
        assert.ok(note.indexOf(reason) >= 0, note);
    });
});
