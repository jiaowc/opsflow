'use strict';
/**
 * 用户列表的筛选扩展点：扩展（如企业版单点登录的「平台状态」）用 registerUserFilter 登记下拉筛选，只在前端过滤已加载的列表；
 * 没登记时（社区版）不出现筛选栏。
 * 下拉放在用户管理页签行右侧、「新建用户」左边（.tab-nav-action[data-for-tab="user-list"]），随页签切换显示。
 * fixture：fixtures/users-grant.html（真实的 i18n、core.js、utils.js、ui.js、modules/users.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const USERS = [
    { id: 1, username: 'admin', realName: '管理员', status: 1, source: 'local', roles: [], extra: { flag: 'x' } },
    { id: 2, username: '张三', realName: '张三', status: 1, source: 'local', roles: [] },
    { id: 3, username: 'bad', realName: 'bad', status: 1, source: 'local', roles: [], extra: { boom: true } }
];

function render(page, users, setup) {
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
            const container = document.createElement('div');
            container.className = 'table-container';
            container.appendChild(table);
            const section = document.createElement('div');
            section.id = 'users-section';
            section.innerHTML = '<div class="tab-nav tab-nav-with-actions"><button class="tab-btn active" data-tab="user-list">用户</button>'
                + '<div class="tab-nav-actions"><span class="tab-nav-action active" data-for-tab="user-list">'
                + '<button class="btn-primary" id="test-create-user">新建用户</button></span>'
                + '<span class="tab-nav-action" data-for-tab="role-management"><button class="btn-primary">新建角色</button></span></div></div>';
            section.appendChild(container);
            document.body.appendChild(section);
        }
        ${setup || ''}
        renderUserList(${JSON.stringify(users)});
        const bar = document.getElementById('userListFilters');
        return {
            bar: bar ? bar.textContent.replace(/\\s+/g, ' ').trim() : null,
            inTabNav: !!(bar && bar.parentElement && bar.parentElement.matches('#users-section .tab-nav-actions .tab-nav-action[data-for-tab="user-list"]')),
            beforeCreate: !!(bar && bar.nextElementSibling && bar.nextElementSibling.id === 'test-create-user'),
            barCount: document.querySelectorAll('#userListFilters').length,
            rowAboveTable: !!(document.querySelector('.table-container') && document.querySelector('.table-container').previousElementSibling
                && document.querySelector('.table-container').previousElementSibling.id === 'userListFilters'),
            options: bar ? [...bar.querySelectorAll('option')].map(o => o.value + '=' + o.textContent) : [],
            first: [...table.querySelectorAll('tbody tr')].map(tr => tr.children[0].textContent.trim()),
            cols: [...table.querySelectorAll('tbody tr')].map(tr => tr.children[0].getAttribute('colspan'))
        };
    })()`);
}

const REGISTER = `registerUserFilter({
    key: 'demo',
    label: () => '演示筛选',
    options: () => [{ value: '', label: '全部' }, { value: 'flag', label: '<只看有标记>' }],
    match(user, value) {
        if (user.extra && user.extra.boom) throw new Error('boom');
        return value !== 'flag' || !!(user.extra && user.extra.flag);
    }
});`;

suite('用户列表：筛选扩展点', '/__test__/core/users-grant.html', ({ test }) => {
    test('没有登记筛选项时（社区版）不出现筛选栏，全部显示', async page => {
        const t = await render(page, USERS);
        assert.strictEqual(t.bar, null);
        assert.deepStrictEqual(t.first, ['admin', '张三', 'bad']);
    });

    test('登记后下拉放在页签行右侧「新建用户」左边（不在表格上方另起一行），默认「全部」不过滤；选项文字转义', async page => {
        const t = await render(page, USERS, REGISTER);
        assert.ok(t.bar.startsWith('演示筛选'), t.bar);
        assert.ok(t.inTabNav, '应在 data-for-tab="user-list" 那组里');
        assert.ok(t.beforeCreate, '应在「新建用户」按钮左边');
        assert.ok(!t.rowAboveTable, '表格上方不再单独一行');
        assert.strictEqual(t.barCount, 1);
        assert.deepStrictEqual(t.options, ['=全部', 'flag=<只看有标记>']);
        assert.deepStrictEqual(t.first, ['admin', '张三', 'bad']);
    });

    test('选中后只显示 match 为真的行，match 出错的行保留；重新渲染保留选中值', async page => {
        await render(page, USERS, REGISTER);
        const t = await page.eval(`(() => {
            setUserListFilter('demo', 'flag');
            const rows = [...document.querySelectorAll('#userList tr')].map(tr => tr.children[0].textContent.trim());
            renderUserList(${JSON.stringify(USERS)});
            const again = [...document.querySelectorAll('#userList tr')].map(tr => tr.children[0].textContent.trim());
            return { rows, again, selected: document.querySelector('[data-user-filter="demo"]').value };
        })()`);
        assert.deepStrictEqual(t.rows, ['admin', 'bad']);
        assert.deepStrictEqual(t.again, ['admin', 'bad']);
        assert.strictEqual(t.selected, 'flag');
    });

    test('没有符合条件的用户时显示提示，整行跨所有列', async page => {
        await render(page, USERS, REGISTER);
        const t = await page.eval(`(() => {
            setUserListFilter('demo', 'flag');
            renderUserList([{ id: 2, username: '张三', status: 1, source: 'local', roles: [] }]);
            const td = document.querySelector('#userList tr td');
            return { text: td.textContent.trim(), colspan: td.getAttribute('colspan') };
        })()`);
        assert.strictEqual(t.text, '没有符合筛选条件的用户');
        assert.strictEqual(t.colspan, '8');
    });
});
