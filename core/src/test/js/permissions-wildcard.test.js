'use strict';
/**
 * 权限管理：内置的「全部权限 *」不能删除、停用或改代码（BP-06）。
 * fixture：fixtures/users-grant.html（真实的 i18n、core.js、utils.js、ui.js、modules/users.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const PERMISSIONS = [
    { id: 1, code: '*', name: '全部权限', status: 1, parentId: 0 },
    { id: 30, code: 'pipeline:view', name: '查看流水线', status: 1, parentId: 0 }
];

/** 换掉 fetch：GET 按地址返回假数据，写请求记录下来 */
async function stubFetch(page) {
    await page.eval(`(() => {
        const list = ${JSON.stringify(PERMISSIONS)};
        window.__requests = [];
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            if (method !== 'GET') {
                window.__requests.push({ url, method, body: opts.body ? JSON.parse(opts.body) : null });
                return Promise.resolve(new Response('{}', { status: 200 }));
            }
            if (url === '/api/permission/list') return Promise.resolve(new Response(JSON.stringify(list)));
            const m = /^\\/api\\/permission\\/(\\d+)$/.exec(url);
            if (m) return Promise.resolve(new Response(JSON.stringify(list.find(p => p.id === Number(m[1])))));
            return Promise.resolve(new Response('', { status: 404 }));
        };
        return true;
    })()`);
}

suite('权限管理：全部权限 *', '/__test__/core/users-grant.html', ({ test }) => {
    test('列表里 * 的删除按钮禁用并有说明，普通权限可删除', async page => {
        await page.eval(`(() => {
            const table = document.createElement('table');
            table.innerHTML = '<tbody id="permissionList"></tbody>';
            document.body.appendChild(table);
            renderPermissionList(${JSON.stringify(PERMISSIONS)});
            return true;
        })()`);
        // 删除在「更多」菜单里（界面改版第 ① 批）：读 ⋯ 按钮上的菜单项
        const buttons = await page.eval(`[...document.querySelectorAll('#permissionList .row-more')]
            .map(b => JSON.parse(b.getAttribute('data-row-menu')).find(i => i.fn === 'deletePermission'))
            .map(d => ({ disabled: !!d.disabled, title: d.reason || '' }))`);
        assert.strictEqual(buttons[0].disabled, true);
        assert.match(buttons[0].title, /全部权限/);
        assert.deepStrictEqual(buttons[1], { disabled: false, title: '' });
    });

    test('编辑 *：代码只读、状态不可改，提交时仍为启用', async page => {
        await stubFetch(page);
        await page.eval(`(editPermission(1), true)`);
        await page.waitFor(`!!document.querySelector('#editPermissionForm input[name="code"]')`);
        const form = await page.eval(`({
            codeReadonly: document.querySelector('#editPermissionForm input[name="code"]').readOnly,
            statusDisabled: document.querySelector('#editPermissionForm input[name="status"]').disabled
        })`);
        assert.deepStrictEqual(form, { codeReadonly: true, statusDisabled: true });
        await page.click('#modalContainer .modal-footer .btn-primary');
        await page.waitFor(`window.__requests.length > 0`);
        const req = await page.eval(`window.__requests[0]`);
        assert.strictEqual(req.url, '/api/permission/1');
        assert.strictEqual(req.body.code, '*');
        assert.strictEqual(req.body.status, 1);
    });

    test('对照：编辑普通权限时代码和状态可改', async page => {
        await stubFetch(page);
        await page.eval(`(editPermission(30), true)`);
        await page.waitFor(`!!document.querySelector('#editPermissionForm input[name="code"]')`);
        const form = await page.eval(`({
            codeReadonly: document.querySelector('#editPermissionForm input[name="code"]').readOnly,
            statusDisabled: document.querySelector('#editPermissionForm input[name="status"]').disabled
        })`);
        assert.deepStrictEqual(form, { codeReadonly: false, statusDisabled: false });
    });
});
