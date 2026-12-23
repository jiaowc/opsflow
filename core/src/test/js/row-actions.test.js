'use strict';
/**
 * 列表行操作（界面改版第 ① 批，待定 1=A）：所有列表的「删除」收进「更多」菜单，行内不再出现红色删除按钮。
 * - 公共 helper renderRowActions(主操作 HTML, 菜单项)：主操作在行里，菜单项进 ⋯ 菜单（复用 utils.js 的 toggleRowActionMenu）；
 * - 删除项 tone:'danger'（菜单里红字），点了仍调原来的删除函数（原确认弹窗）；不能删的（当前用户、ADMIN 角色、* 权限）菜单项置灰并说明原因；
 * - 流水线列表（待定 2）：行内留 运行 / 回滚 / 编辑，实例和删除进「更多」。
 * fixture：fixtures/row-actions.html（真实的 i18n、core.js、utils.js、ui.js、各列表模块和 style.css，请求全部挂起，数据直接传给渲染函数）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/**
 * 渲染一个列表，返回：行内有没有删除按钮、每行有没有 ⋯、第一行菜单里的项；再点「删除」看调到了哪个函数。
 * render：渲染列表的表达式（可以 await）；list：tbody 的 id；fn：删除函数名（换成桩，记下参数）
 */
function inspect(page, render, list, fn) {
    return page.eval(`(async () => {
        const calls = [];
        window.${fn} = (...args) => { calls.push(args); };
        await (${render});
        const tbody = document.getElementById(${JSON.stringify(list)});
        const rows = [...tbody.querySelectorAll('tr')];
        const inlineDanger = rows.flatMap(r => [...r.querySelectorAll('.btn-danger')].map(b => b.textContent.trim()));
        const more = rows.map(r => !!r.querySelector('.row-more'));
        const trigger = rows[0] && rows[0].querySelector('.row-more');
        if (trigger) trigger.click();
        const menu = document.querySelector('.row-menu');
        const items = menu ? [...menu.querySelectorAll('.row-menu-item')].map(i => ({
            text: i.querySelector('span').textContent, danger: i.classList.contains('is-danger'), disabled: i.getAttribute('aria-disabled') === 'true',
            reason: (i.querySelector('.row-menu-reason') || {}).textContent || null
        })) : [];
        const del = menu && [...menu.querySelectorAll('.row-menu-item.is-danger')].find(i => i.getAttribute('aria-disabled') !== 'true');
        if (del) del.click();
        else if (typeof closeRowActionMenu === 'function') closeRowActionMenu(false);
        return { rows: rows.length, inlineDanger, more, items, calls };
    })()`);
}

/** 断言：行内没有红色删除按钮，每行有 ⋯，菜单里有红字「删除」，点了调删除函数 */
function assertDeleteInMenu(r, expectedArgs) {
    assert.ok(r.rows > 0, '列表没有渲染出行');
    assert.deepStrictEqual(r.inlineDanger, [], '行内不应再有删除按钮');
    assert.ok(r.more.every(Boolean), '每一行都应有「更多」按钮：' + JSON.stringify(r.more));
    const del = r.items.find(i => i.text === '删除');
    assert.ok(del && del.danger, '菜单里应有红字「删除」：' + JSON.stringify(r.items));
    assert.deepStrictEqual(r.calls, [expectedArgs]);
}

const CASES = [
    ['集群', `renderClusterList([{ id: 11, clusterName: 'demo-k8s', server: 'https://k8s.example.com', envNames: [], envCount: 0, status: 'ACTIVE', remark: '' }])`, 'clusterList', 'deleteCluster', [11]],
    ['服务', `(cachedServiceList = [{ id: 12, name: 'shop-ui', serviceType: 'frontend', status: 1 }], applyServiceFilters())`, 'serviceList', 'deleteService', [12]],
    ['环境', `renderEnvList([{ id: 13, name: 'dev', envType: 'nonprod', status: 1 }])`, 'envList', 'deleteEnv', [13]],
    ['组件', `renderComponentList([{ id: 14, name: 'github', type: 'github', url: 'https://github.com', authType: 'token', status: 1 }])`, 'componentList', 'deleteComponent', [14]],
    ['流水线模版', `renderPipelineList([{ id: 15, name: 'service-pipeline', pipelineType: 'cicd', steps: [], status: 1 }])`, 'pipelineList', 'deletePipeline', [15]],
    ['步骤', `renderStepDefList([{ id: 16, name: '拉取代码', stepType: 'git_clone', phase: 'ci', status: 1 }])`, 'stepDefList', 'deleteStepDef', [16]],
    ['凭据', `renderCredentialList([{ id: 17, name: 'gh-token', credentialType: 'token', status: 1 }])`, 'credentialList', 'deleteCredential', [17]],
    ['Dockerfile 模版', `(window.fetch = async () => new Response(JSON.stringify([{ id: 18, name: 'java', status: 1 }])), loadDockerfileTemplates())`, 'dockerfileTemplateList', 'deletePipelineTemplate', [18, 'dockerfile']],
    ['Deployment 模版', `(window.fetch = async () => new Response(JSON.stringify([{ id: 19, name: 'web', status: 1 }])), loadDeploymentTemplates())`, 'deploymentTemplateList', 'deletePipelineTemplate', [19, 'deployment']],
    ['Service 模版', `(window.fetch = async () => new Response(JSON.stringify([{ id: 20, name: 'svc', status: 1 }])), loadServiceTemplates())`, 'serviceTemplateList', 'deletePipelineTemplate', [20, 'service']],
    ['视图', `renderPipelineViewsAdminList([{ id: 21, name: 'dev', envName: 'dev', roleNames: [] }])`, 'pipelineViewList', 'deletePipelineView', [21]],
    ['项目', `(window.loadProjectOptions = async () => [{ id: 22, name: 'demo-shop', myRole: 'OWNER', memberCount: 1, serviceCount: 2 }], loadProjects())`, 'projectList', 'deleteProject', [22]],
    ['用户', `renderUserList([{ id: 23, username: 'bob', realName: '鲍勃', status: 1, roles: [] }])`, 'userList', 'deleteUser', [23]],
    ['角色', `renderRoleList([{ id: 24, name: '开发者', code: 'DEVELOPER', status: 1, permissions: [] }])`, 'roleList', 'deleteRole', [24]],
    ['权限', `renderPermissionList([{ id: 25, name: '流水线运行', code: 'pipeline:run', status: 1 }])`, 'permissionList', 'deletePermission', [25]],
    ['节点', `renderNodeList([{ id: 26, name: 'build-node-01', nodeType: 'build', host: '198.51.100.11', port: 22, status: 1 }])`, 'nodeList', 'deleteNode', [26]]
];

suite('列表行操作：删除收进「更多」', '/__test__/core/row-actions.html', ({ test }) => {
    for (const [name, render, list, fn, args] of CASES) {
        test(`${name}列表：行内没有删除按钮，「更多」菜单里有红字删除，点了走原删除函数`, async page => {
            assertDeleteInMenu(await inspect(page, render, list, fn), args);
            assert.deepStrictEqual(page.errors(), []);
        });
    }

    test('不能删的行：当前用户、ADMIN 角色、* 权限的「删除」在菜单里置灰并写明原因', async page => {
        const user = await inspect(page, `renderUserList([{ id: 1, username: 'admin', status: 1, roles: [] }])`, 'userList', 'deleteUser');
        const role = await inspect(page, `renderRoleList([{ id: 1, name: '管理员', code: 'ADMIN', status: 1, permissions: [] }])`, 'roleList', 'deleteRole');
        const perm = await inspect(page, `renderPermissionList([{ id: 1, name: '全部权限', code: '*', status: 1 }])`, 'permissionList', 'deletePermission');
        const zh = await page.eval(`[t('users.msg.deleteSelfLocked'), t('users.role.adminDeleteLocked'), t('users.permission.wildcardLocked')]`);
        [user, role, perm].forEach((r, i) => {
            const del = r.items.find(it => it.text === '删除');
            assert.deepStrictEqual(del, { text: '删除', danger: true, disabled: true, reason: zh[i] });
            assert.deepStrictEqual(r.calls, []);
        });
    });

    test('renderRowActions：主操作原样放在行里，菜单项进 ⋯；没有菜单项时不出 ⋯', async page => {
        const r = await page.eval(`(() => {
            const box = document.createElement('div');
            box.innerHTML = renderRowActions('<button class="btn-edit">修改</button>', [{ label: '删除', fn: 'noop', args: [1], tone: 'danger' }]);
            const empty = document.createElement('div');
            empty.innerHTML = renderRowActions('<button class="btn-edit">修改</button>', []);
            return {
                wrapper: box.firstElementChild.className,
                primary: [...box.querySelectorAll('.btn-edit')].map(b => b.textContent),
                more: !!box.querySelector('.row-more'),
                emptyMore: !!empty.querySelector('.row-more')
            };
        })()`);
        assert.deepStrictEqual(r, { wrapper: 'table-actions', primary: ['修改'], more: true, emptyMore: false });
    });
});
