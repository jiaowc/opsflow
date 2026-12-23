'use strict';
/**
 * 用户列表的扩展列：扩展（如企业版单点登录）用 registerUserColumn 登记一列，插在「来源」后面；
 * 没登记时（社区版）表头和单元格都没有这一列。
 * fixture：fixtures/users-grant.html（真实的 i18n、core.js、utils.js、ui.js、modules/users.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const USERS = [
    { id: 1, username: 'admin', realName: '管理员', status: 1, source: 'local', roles: [], extra: { demoId: 'd-1' } },
    { id: 2, username: '张三', realName: '张三', status: 1, source: 'local', roles: [] }
];

/** 照 dashboard.html 的用户表头建表，渲染后返回表头文字和每行单元格文字 */
function render(page, users) {
    return page.eval(`(() => {
        currentUser = { userId: 1, username: 'admin', permissions: ['*'], twoFactor: { policy: 'off' } };
        let table = document.getElementById('test-user-table');
        if (!table) {
            table = document.createElement('table');
            table.id = 'test-user-table';
            table.innerHTML = '<thead><tr>'
                + '<th data-i18n="users.form.username">用户名</th>'
                + '<th data-i18n="users.form.realName">真实姓名</th>'
                + '<th data-i18n="users.form.source">来源</th>'
                + '<th data-i18n="users.form.email">邮箱</th>'
                + '<th data-i18n="users.form.phone">手机号</th>'
                + '<th data-i18n="users.form.roles">角色</th>'
                + '<th class="user-two-factor-col" data-i18n="users.col.twoFactor">两步验证</th>'
                + '<th data-i18n="common.status">状态</th>'
                + '<th data-i18n="common.actions">操作</th>'
                + '</tr></thead><tbody id="userList"></tbody>';
            const section = document.createElement('div');
            section.id = 'users-section';
            section.appendChild(table);
            document.body.appendChild(section);
        }
        renderUserList(${JSON.stringify(users)});
        const visible = el => el.style.display !== 'none';
        return {
            headers: [...table.querySelectorAll('thead th')].filter(visible).map(th => th.textContent.trim()),
            rows: [...table.querySelectorAll('tbody tr')].map(tr => [...tr.children].filter(visible).map(td => td.textContent.trim()))
        };
    })()`);
}

suite('用户列表：扩展列', '/__test__/core/users-grant.html', ({ test }) => {
    test('没有登记扩展列时（社区版）表头和行都不多出列', async page => {
        const t = await render(page, USERS);
        assert.deepStrictEqual(t.headers, ['用户名', '真实姓名', '来源', '邮箱', '手机号', '角色', '状态', '操作']);
        assert.strictEqual(t.rows[0].length, t.headers.length);
    });

    test('登记的列插在「来源」后面，单元格用 render 的结果；重复渲染不会多出表头', async page => {
        await page.eval(`(() => {
            registerUserColumn({
                key: 'demo',
                header: () => '演示列',
                render: user => escapeHtml((user.extra && user.extra.demoId) || '—')
            });
            return true;
        })()`);
        await render(page, USERS);
        const t = await render(page, USERS);
        assert.deepStrictEqual(t.headers, ['用户名', '真实姓名', '来源', '演示列', '邮箱', '手机号', '角色', '状态', '操作']);
        assert.strictEqual(t.rows[0][3], 'd-1');
        assert.strictEqual(t.rows[1][3], '—');
        assert.strictEqual(t.rows[0].length, t.headers.length);
        assert.strictEqual(await page.eval('userListColumnCount()'), 9);
    });

    test('同一个 key 只登记一次；render 出错时该格显示「—」，不影响整表', async page => {
        await page.eval(`(() => {
            registerUserColumn({ key: 'boom', header: () => '出错列', render: () => { throw new Error('x'); } });
            registerUserColumn({ key: 'boom', header: () => '重复', render: () => 'dup' });
            return true;
        })()`);
        const t = await render(page, USERS);
        assert.deepStrictEqual(t.headers, ['用户名', '真实姓名', '来源', '出错列', '邮箱', '手机号', '角色', '状态', '操作']);
        assert.strictEqual(t.rows[0][3], '—');
        assert.strictEqual(t.rows.length, 2);
    });
});
