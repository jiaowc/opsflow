'use strict';
/**
 * 用户管理、项目成员：
 * - 只有角色管理（或权限管理）权限的人进入用户管理，显示的是自己能看的页签，不去请求用户列表；
 *   切换语言（重新进入页面）后停在原来的页签。
 * - 项目成员的角色下拉：改完仍然立即保存，但成功要提示；把自己从项目管理员降级要先确认；失败恢复原值。
 * - 每次打开成员弹窗重新取候选用户（页面打开期间新建的用户也能加进来）。
 * - 用户列表、项目列表接口失败时显示「加载失败：原因」，不显示空状态。
 * - 成员弹窗里的搜索框和下拉框套用弹窗表单的统一样式。
 * fixture：fixtures/users-projects.html（真实的 i18n、core.js、utils.js、ui.js、projects.js、users.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const PROJECT = { id: 3, name: 'shop', myRole: 'ADMIN', memberCount: 2, serviceCount: 1 };
const MEMBERS = [{ userId: 5, name: '我自己', role: 'ADMIN' }, { userId: 6, name: '张三', role: 'DEVELOPER' }];

/**
 * routes：{ 'METHOD 地址': [状态码, 响应体] }，没配的请求一直挂起。记录所有请求、notify；confirmDialog 按 confirm 应答。
 */
async function stub(page, routes, opts) {
    await page.eval(`(() => {
        window.__requests = [];
        window.__toasts = [];
        window.__confirms = [];
        currentUser = { userId: 5, username: 'me', permissions: ['*'] };
        const confirmAnswer = ${JSON.stringify(!!(opts && opts.confirm))};
        window.confirmDialog = (message) => { window.__confirms.push(String(message)); return Promise.resolve(confirmAnswer); };
        window.notify = (message, type) => { window.__toasts.push({ message: String(message), type: type || null }); };
        const routes = ${JSON.stringify(routes)};
        window.fetch = (url, o) => {
            const key = ((o && o.method) || 'GET') + ' ' + url;
            window.__requests.push(key);
            const hit = routes[key];
            if (hit === undefined) return new Promise(() => {});
            return Promise.resolve(new Response(JSON.stringify(hit[1]), { status: hit[0] }));
        };
        return true;
    })()`);
}

function settle(page) {
    return page.eval('new Promise(r => setTimeout(() => r(true), 50))');
}

async function openMembers(page) {
    await page.eval('showProjectMembersModal(3).then(() => true)');
    await page.waitFor(`!!document.querySelector('.project-member-table select')`);
}

suite('用户管理：按可见页签进入', '/__test__/core/users-projects.html', ({ test }) => {
    test('只有角色管理权限：进入后显示角色管理，不请求用户列表', async page => {
        await stub(page, { 'GET /api/role/list': [200, []] });
        await page.eval(`(() => {
            document.querySelector('[data-tab="user-list"]').style.display = 'none';
            document.querySelector('[data-tab="permission-management"]').style.display = 'none';
            loadUsersPage();
            return true;
        })()`);
        await settle(page);
        const s = await page.eval(`({
            active: document.querySelector('#users-section .tab-btn.active').dataset.tab,
            content: document.querySelector('.user-tab-content.active').id,
            requests: window.__requests })`);
        assert.strictEqual(s.active, 'role-management');
        assert.strictEqual(s.content, 'role-management-tab');
        assert.ok(!s.requests.includes('GET /api/user/list'), JSON.stringify(s.requests));
    });

    test('停在角色管理时重新进入页面（如切换语言）：仍停在角色管理', async page => {
        await stub(page, { 'GET /api/role/list': [200, []], 'GET /api/user/list': [200, []] });
        await page.eval(`(() => { showUserTab('role-management', document.querySelector('[data-tab="role-management"]')); loadUsersPage(); return true; })()`);
        await settle(page);
        assert.strictEqual(await page.eval(`document.querySelector('.user-tab-content.active').id`), 'role-management-tab');
    });

    test('用户列表接口 500：显示「加载失败：原因」，不显示「暂无用户数据」', async page => {
        await stub(page, { 'GET /api/user/list': [500, { message: '数据库不可用' }] });
        await page.eval('loadUsers().then(() => true)');
        const s = await page.eval(`({ text: document.getElementById('userList').textContent.trim(),
            error: !!document.querySelector('#userList td.is-error') })`);
        assert.strictEqual(s.text, await page.eval(`t('common.loadFailedWith', { reason: '数据库不可用' })`));
        assert.strictEqual(s.error, true);
    });
});

suite('项目：列表失败和成员角色', '/__test__/core/users-projects.html', ({ test }) => {
    test('项目列表接口 403：显示「加载失败：原因」，不显示「还没有加入任何项目」', async page => {
        await stub(page, { 'GET /api/project/list': [403, { message: '无权限执行此操作' }] });
        await page.eval('loadProjects().then(() => true)');
        const s = await page.eval(`({ text: document.getElementById('projectList').textContent.trim(),
            error: !!document.querySelector('#projectList td.is-error') })`);
        assert.strictEqual(s.text, await page.eval(`t('common.loadFailedWith', { reason: '无权限执行此操作' })`));
        assert.strictEqual(s.error, true);
    });

    test('改别人的角色：保存后提示成功', async page => {
        await stub(page, {
            'GET /api/project/list': [200, [PROJECT]],
            'GET /api/project/3/members': [200, MEMBERS],
            'GET /api/project/user-options': [200, []],
            'POST /api/project/3/members': [200, true]
        });
        await openMembers(page);
        await page.eval(`(() => {
            const sel = document.querySelectorAll('.project-member-table select')[1];
            sel.value = 'VIEWER';
            sel.dispatchEvent(new Event('change'));
            return true;
        })()`);
        await settle(page);
        assert.ok((await page.eval('window.__requests')).includes('POST /api/project/3/members'));
        assert.deepStrictEqual(await page.eval('window.__toasts'),
            [{ message: await page.eval(`t('projects.msg.roleUpdated')`), type: 'success' }]);
    });

    test('把自己从项目管理员降级：先确认，取消后不保存、下拉恢复原值', async page => {
        await stub(page, {
            'GET /api/project/list': [200, [PROJECT]],
            'GET /api/project/3/members': [200, MEMBERS],
            'GET /api/project/user-options': [200, []],
            'POST /api/project/3/members': [200, true]
        }, { confirm: false });
        await openMembers(page);
        await page.eval(`(() => {
            const sel = document.querySelectorAll('.project-member-table select')[0];
            sel.value = 'DEVELOPER';
            sel.dispatchEvent(new Event('change'));
            return true;
        })()`);
        await settle(page);
        assert.strictEqual((await page.eval('window.__confirms')).length, 1);
        assert.ok(!(await page.eval('window.__requests')).includes('POST /api/project/3/members'));
        assert.strictEqual(await page.eval(`document.querySelectorAll('.project-member-table select')[0].value`), 'ADMIN');
    });

    test('保存失败：提示原因，下拉恢复原值', async page => {
        await stub(page, {
            'GET /api/project/list': [200, [PROJECT]],
            'GET /api/project/3/members': [200, MEMBERS],
            'GET /api/project/user-options': [200, []],
            'POST /api/project/3/members': [400, { message: '项目至少要保留一个管理员' }]
        });
        await openMembers(page);
        // 失败后的重新加载挂起，确认恢复原值不依赖重新加载
        await page.eval(`(() => {
            const sel = document.querySelectorAll('.project-member-table select')[1];
            const origFetch = window.fetch;
            window.fetch = (url, o) => (url === '/api/project/3/members' && !(o && o.method)) ? new Promise(() => {}) : origFetch(url, o);
            sel.value = 'VIEWER';
            sel.dispatchEvent(new Event('change'));
            return true;
        })()`);
        await settle(page);
        assert.strictEqual(await page.eval(`document.querySelectorAll('.project-member-table select')[1].value`), 'DEVELOPER');
        const toasts = await page.eval('window.__toasts');
        assert.strictEqual(toasts.length, 1);
        assert.ok(toasts[0].message.includes('项目至少要保留一个管理员'), toasts[0].message);
        assert.strictEqual(toasts[0].type, 'error');
    });

    test('每次打开成员弹窗都重新取候选用户', async page => {
        await stub(page, {
            'GET /api/project/list': [200, [PROJECT]],
            'GET /api/project/3/members': [200, MEMBERS],
            'GET /api/project/user-options': [200, [{ id: 8, name: '新同事' }]]
        });
        await openMembers(page);
        await page.eval('closeModal(), true');
        await openMembers(page);
        const n = (await page.eval('window.__requests')).filter(r => r === 'GET /api/project/user-options').length;
        assert.strictEqual(n, 2);
    });

    test('成员弹窗的搜索框、下拉框和弹窗表单的样式一致', async page => {
        await stub(page, {
            'GET /api/project/list': [200, [PROJECT]],
            'GET /api/project/3/members': [200, MEMBERS],
            'GET /api/project/user-options': [200, [{ id: 8, name: '新同事' }]]
        });
        await openMembers(page);
        const s = await page.eval(`(() => {
            const pick = el => { const c = getComputedStyle(el); return [c.paddingTop, c.paddingLeft, c.borderTopWidth, c.borderTopColor, c.borderRadius, c.fontSize].join(' '); };
            return {
                refInput: pick(document.getElementById('refInput')),
                refSelect: pick(document.getElementById('refSelect')),
                search: pick(document.querySelector('.project-member-add input[type="text"]')),
                addRole: pick(document.getElementById('projectMemberRole')),
                rowRole: pick(document.querySelector('.project-member-table select'))
            };
        })()`);
        assert.strictEqual(s.search, s.refInput);
        assert.strictEqual(s.addRole, s.refSelect);
        assert.strictEqual(s.rowRole, s.refSelect);
    });
});
