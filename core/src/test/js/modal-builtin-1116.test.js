'use strict';
/**
 * 内置弹窗保持 800 宽单列的样式（不用分档定宽和两列排版）：
 * - 打开的弹窗没有档位类（.modal-sm～.modal-full），宽度是公共 .modal 的 800；
 * - 表单不用 .form-grid 两列；
 * - 流水线任务、流水线模版表单用 .modal-form-scroll 自己滚动，不写行内 max-height（只有一层滚动条）。
 * showModal 的 size 能力和公共样式仍保留，由 modal-size.test.js 覆盖。
 * 例外：服务弹窗改为 md 640、步骤弹窗改为 ml 720，由 modal-width-service-step.test.js 覆盖；
 *       环境、项目弹窗改为 md 640，由 modal-width-env-project.test.js 覆盖。
 * fixture：fixtures/modal-layout.html（流水线任务、节点、用户）、fixtures/delete-reject.html（集群、流水线模版），
 * 测试浏览器窗口 1280 宽。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 换掉 fetch：GET 按地址前缀（最长匹配）应答，没登记的返回空数组；写请求一律不发出 */
async function stub(page) {
    await page.eval(`(() => {
        currentUser = { authenticated: true, username: 'admin', permissions: ['*'] };
        window.canPipeline = () => true;
        window.hasPermission = () => true;
        window.notify = () => {};
        window.getServicesList = async () => [{ id: 3, name: 'order-service', code: 'order-service', status: 1 }];
        const answers = {
            '/api/pipeline/list': [{ id: 8, name: '后端构建部署', description: 'Maven 构建、推镜像、K8s 部署', pipelineType: 'cicd', status: 1 }],
            '/api/build/envs': [{ id: 5, name: 'dev' }, { id: 6, name: 'prod' }],
            '/api/pipeline-run/7': { id: 7, envId: 5, serviceId: 3, pipelineTemplateId: 8, gitType: 'branch', branch: 'main', editable: true },
            '/api/service/4': { id: 4, projectId: 1, name: 'order-service', serviceType: 'backend', servicePort: 8080,
                gitRepoPath: 'shop/order-service', componentId: 2, ownerUserId: 1, status: 1 },
            '/api/node/2': { id: 2, name: 'build-01', nodeType: 'build', label: 'java', host: '10.0.0.8', port: 22,
                workDir: '/data/opsflow', authType: 'password', username: 'root' },
            '/api/user/1': { id: 1, username: 'dev1', realName: '张三', email: 'dev1@example.com', source: 'local', status: 1, roleIds: [1] },
            '/api/role/list': [{ id: 1, name: '管理员' }],
            '/api/cluster/list': [{ id: 4, name: 'prod-k8s', server: 'https://10.0.0.10:6443' }],
            '/api/env/5': { id: 5, name: 'prod', envType: 'prod', clusterId: 4, k8sNamespace: 'shop-prod', status: 1 },
            '/api/cluster/4': { id: 4, name: 'prod-k8s', server: 'https://10.0.0.10:6443', credentialId: 7, status: 1 }
        };
        window.fetch = (url, opts) => {
            const u = String(url);
            if (opts && opts.method && opts.method !== 'GET') return new Promise(() => {});
            const key = Object.keys(answers).sort((a, b) => b.length - a.length).find(k => u.startsWith(k));
            return Promise.resolve(new Response(JSON.stringify(key ? answers[key] : [])));
        };
        return true;
    })()`);
}

/** 打开弹窗，返回弹窗宽度、档位类、表单里有没有 .form-grid，以及指定表单的滚动写法 */
async function open(page, script, formId) {
    await stub(page);
    return page.eval(`(async () => {
        document.getElementById('modalContainer').innerHTML = '';
        await (${script});
        await new Promise(r => setTimeout(r, 200));
        const modal = document.querySelector('#modalContainer .modal');
        const form = ${JSON.stringify(formId || '')} ? document.getElementById(${JSON.stringify(formId || '')}) : null;
        return {
            width: Math.round(modal.getBoundingClientRect().width),
            sizeClass: (modal.className.match(/\\bmodal-(sm|md|ml|lg|xl|full)\\b/) || [''])[0],
            grid: !!modal.querySelector('.form-grid'),
            scrollClass: form ? form.classList.contains('modal-form-scroll') : null,
            inlineMaxHeight: form ? form.style.maxHeight : null
        };
    })()`);
}

function assert1116(s, label) {
    assert.deepStrictEqual({ width: s.width, sizeClass: s.sizeClass, grid: s.grid }, { width: 800, sizeClass: '', grid: false },
        label + ' 应是 800 宽单列：' + JSON.stringify(s));
}

suite('内置弹窗保持 800 宽单列：流水线任务、节点、用户', '/__test__/core/modal-layout.html', ({ test }) => {
    test('新建、编辑流水线任务：800 单列，表单用 modal-form-scroll、不写行内 max-height', async page => {
        for (const [label, script, formId] of [
            ['新建流水线任务', 'showCreatePipelineTaskModal()', 'createPipelineTaskForm'],
            ['编辑流水线任务', 'showEditPipelineTaskModal(7)', 'editPipelineTaskForm']
        ]) {
            const s = await open(page, script, formId);
            assert1116(s, label);
            assert.strictEqual(s.scrollClass, true, label + ' 应带 modal-form-scroll');
            assert.strictEqual(s.inlineMaxHeight, '', label + ' 不应写行内 max-height');
        }
        assert.deepStrictEqual(page.errors(), []);
    });

    test('新建、编辑节点：800 单列', async page => {
        assert1116(await open(page, 'Promise.resolve(showCreateNodeModal())'), '新建节点');
        assert1116(await open(page, 'editNode(2)'), '编辑节点');
    });

    test('新建、编辑用户：800 单列', async page => {
        assert1116(await open(page, 'showAddUserModal()'), '新建用户');
        assert1116(await open(page, 'editUser(1)'), '编辑用户');
    });
});

suite('内置弹窗保持 800 宽单列：集群、流水线模版', '/__test__/core/delete-reject.html', ({ test }) => {
    test('新建、编辑集群：800 单列', async page => {
        assert1116(await open(page, 'showCreateClusterModal()'), '新建集群');
        assert1116(await open(page, 'editCluster(4)'), '编辑集群');
    });

    test('新建流水线模版：800 单列，表单用 modal-form-scroll', async page => {
        const s = await open(page, 'showAddPipelineModal()', 'createPipelineForm');
        assert1116(s, '新建流水线模版');
        assert.strictEqual(s.scrollClass, true);
        assert.strictEqual(s.inlineMaxHeight, '');
    });
});
