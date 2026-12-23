'use strict';
/**
 * 用户管理：「新建用户 / 新建角色 / 新建权限」放在页签那一行的右侧，只显示当前页签的按钮；
 * 页签内容里不再单独占一行放按钮。按钮仍按 data-permission 显示（没有权限时隐藏）。
 * fixture：fixtures/users-tab-actions.html（真实的 dashboard.html 结构 + users.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 显示用户管理区块，按给定权限刷新按钮，再切到指定页签，返回页签行和各按钮的状态 */
function state(tab, permissions) {
    return `(() => {
        currentUser = { authenticated: true, username: 'admin', permissions: ${JSON.stringify(permissions || ['*'])} };
        window.loadUsers = window.loadRoles = window.loadPermissions = () => {};
        document.querySelectorAll('.content-section').forEach(s => s.classList.remove('active'));
        const section = document.getElementById('users-section');
        section.classList.add('active');
        section.style.display = 'block';
        applyI18n(document);
        applyPermissionUI();
        const btn = section.querySelector('.tab-nav .tab-btn[data-tab="${tab}"]');
        showUserTab('${tab}', btn);
        const nav = section.querySelector('.tab-nav');
        const navRect = nav.getBoundingClientRect();
        const visible = el => !!el && el.offsetParent !== null && el.getBoundingClientRect().width > 0;
        const actions = Array.from(nav.querySelectorAll('button.btn-primary')).map(b => {
            const r = b.getBoundingClientRect();
            return {
                text: b.textContent.trim(),
                visible: visible(b),
                inRow: r.top >= navRect.top - 1 && r.bottom <= navRect.bottom + 1,
                rightGap: Math.round(navRect.right - r.right)
            };
        });
        const inTabBodies = Array.from(section.querySelectorAll('.user-tab-content button.btn-primary'))
            .map(b => b.textContent.trim());
        return { actions, inTabBodies };
    })()`;
}

suite('用户管理：新建按钮在页签行右侧', '/__test__/core/users-tab-actions.html', ({ test }) => {
    test('三个新建按钮都在页签行里，页签内容里不再放新建按钮', async page => {
        const s = await page.eval(state('user-list'));
        assert.deepStrictEqual(s.actions.map(a => a.text), ['新建用户', '新建角色', '新建权限']);
        assert.deepStrictEqual(s.inTabBodies, []);
    });

    test('用户列表页签：只显示「新建用户」，和页签同一行、靠右', async page => {
        const s = await page.eval(state('user-list'));
        const shown = s.actions.filter(a => a.visible);
        assert.deepStrictEqual(shown.map(a => a.text), ['新建用户']);
        assert.ok(shown[0].inRow, '按钮应在页签行内');
        assert.ok(shown[0].rightGap >= 0 && shown[0].rightGap <= 16, '按钮应贴右：' + shown[0].rightGap);
    });

    test('切到角色管理 / 权限管理，右侧换成对应按钮', async page => {
        let s = await page.eval(state('role-management'));
        assert.deepStrictEqual(s.actions.filter(a => a.visible).map(a => a.text), ['新建角色']);
        s = await page.eval(state('permission-management'));
        assert.deepStrictEqual(s.actions.filter(a => a.visible).map(a => a.text), ['新建权限']);
        s = await page.eval(state('user-list'));
        assert.deepStrictEqual(s.actions.filter(a => a.visible).map(a => a.text), ['新建用户']);
    });

    test('按钮按权限显示：有角色管理权限才显示「新建角色」', async page => {
        let s = await page.eval(state('role-management', ['role:manage']));
        assert.deepStrictEqual(s.actions.filter(a => a.visible).map(a => a.text), ['新建角色']);
        s = await page.eval(state('role-management', ['user:manage']));
        assert.deepStrictEqual(s.actions.filter(a => a.visible).map(a => a.text), []);
    });
});
