'use strict';
/**
 * 用户、角色列表：后端不允许删除的行（当前登录的自己、内置管理员角色 ADMIN），删除项禁用并说明原因（UE-19）。
 * 删除在「更多」菜单里（界面改版第 ① 批），这里读 ⋯ 按钮上的菜单项。
 * fixture：fixtures/users-grant.html（真实的 i18n、core.js、utils.js、ui.js、modules/users.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 建一个 tbody 并调用渲染函数，返回各行删除按钮的状态 */
function renderAndReadDeleteButtons(page, tbodyId, renderCall) {
    return page.eval(`(() => {
        currentUser = { userId: 1, username: 'admin', permissions: ['*'], twoFactor: { policy: 'off' } };
        const table = document.createElement('table');
        table.innerHTML = '<tbody id="${tbodyId}"></tbody>';
        document.body.appendChild(table);
        ${renderCall};
        // 删除在「更多」菜单里：读 ⋯ 按钮上的菜单项（disabled、reason 即置灰和原因）
        return [...document.querySelectorAll('#${tbodyId} tr')].map(tr => {
            const items = JSON.parse(tr.querySelector('.row-more').getAttribute('data-row-menu'));
            const del = items.find(i => i.fn === 'delete' + ${JSON.stringify(tbodyId === 'userList' ? 'User' : 'Role')});
            return { disabled: !!del.disabled, title: del.reason || '' };
        });
    })()`);
}

suite('用户、角色列表：不能删除的行', '/__test__/core/users-grant.html', ({ test }) => {
    test('用户列表：自己那一行的删除按钮禁用并说明原因，其他人可删除', async page => {
        const users = [
            { id: 1, username: 'admin', status: 1, source: 'local', roles: [] },
            { id: 2, username: 'dev', status: 1, source: 'local', roles: [] }
        ];
        const rows = await renderAndReadDeleteButtons(page, 'userList', `renderUserList(${JSON.stringify(users)})`);
        assert.strictEqual(rows[0].disabled, true);
        assert.match(rows[0].title, /自己/);
        assert.deepStrictEqual(rows[1], { disabled: false, title: '' });
    });

    test('角色列表：内置管理员角色的删除按钮禁用并说明原因，其他角色可删除', async page => {
        const roles = [
            { id: 1, code: 'ADMIN', name: '管理员', status: 1, permissions: [] },
            { id: 4, code: 'VIEWER', name: '只读用户', status: 1, permissions: [] }
        ];
        const rows = await renderAndReadDeleteButtons(page, 'roleList', `renderRoleList(${JSON.stringify(roles)})`);
        assert.strictEqual(rows[0].disabled, true);
        assert.match(rows[0].title, /管理员角色/);
        assert.deepStrictEqual(rows[1], { disabled: false, title: '' });
    });
});
