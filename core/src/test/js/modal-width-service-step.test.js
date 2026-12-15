'use strict';
/**
 * 服务、步骤弹窗定宽：
 * - 新建、编辑服务：md 档 640，仍是单列（不用 .form-grid）；
 * - 新建、编辑步骤：ml 档 720，选了步骤类型（内容区变多）后宽度不变；
 * - 同页其他内置弹窗不受影响，仍是公共 .modal 的 800、不带档位类（其余内置弹窗由 modal-builtin-1116.test.js 覆盖）。
 * fixture：fixtures/modal-layout.html（服务、流水线任务）、fixtures/delete-reject.html（步骤、流水线模版），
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
            '/api/pipeline/list': [{ id: 8, name: '后端构建部署', pipelineType: 'cicd', status: 1 }],
            '/api/build/envs': [{ id: 5, name: 'dev' }],
            '/api/service/4': { id: 4, projectId: 1, name: 'order-service', serviceType: 'backend', servicePort: 8080,
                gitRepoPath: 'shop/order-service', componentId: 2, ownerUserId: 1, status: 1 },
            '/api/pipeline-step-def/9': { id: 9, name: '后端构建', stepType: 'build', phase: 'ci', status: 1,
                contentConfig: { buildCommand: 'mvn -B clean package -DskipTests' } }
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

/** 打开弹窗（可再执行 after），返回弹窗宽度、视口宽度、档位类、表单里有没有 .form-grid */
async function open(page, script, after) {
    await stub(page);
    return page.eval(`(async () => {
        document.getElementById('modalContainer').innerHTML = '';
        await (${script});
        await new Promise(r => setTimeout(r, 200));
        ${after || ''}
        const modal = document.querySelector('#modalContainer .modal');
        return {
            width: Math.round(modal.getBoundingClientRect().width),
            viewport: window.innerWidth,
            sizeClass: (modal.className.match(/\\bmodal-(sm|md|ml|lg|xl|full)\\b/) || [''])[0],
            grid: !!modal.querySelector('.form-grid')
        };
    })()`);
}

const capped = (px, viewport) => Math.round(Math.min(px, viewport * 0.9));

function expectWidth(s, px, sizeClass, label) {
    assert.deepStrictEqual({ width: s.width, sizeClass: s.sizeClass, grid: s.grid },
        { width: capped(px, s.viewport), sizeClass, grid: false }, label + '：' + JSON.stringify(s));
}

suite('服务弹窗定宽 640', '/__test__/core/modal-layout.html', ({ test }) => {
    test('新建、编辑服务：md 档 640，单列', async page => {
        expectWidth(await open(page, 'Promise.resolve(showCreateServiceModal())'), 640, 'modal-md', '新建服务');
        expectWidth(await open(page, 'editService(4)'), 640, 'modal-md', '编辑服务');
        assert.deepStrictEqual(page.errors(), []);
    });

    test('同页其他弹窗不变：流水线任务仍是 800、无档位类', async page => {
        expectWidth(await open(page, 'showCreatePipelineTaskModal()'), 800, '', '新建流水线任务');
    });
});

suite('步骤弹窗定宽 720', '/__test__/core/delete-reject.html', ({ test }) => {
    test('新建步骤：ml 档 720；选了镜像制作、渲染模版后宽度不变', async page => {
        expectWidth(await open(page, 'Promise.resolve(showCreateStepDefModal())'), 720, 'modal-ml', '新建步骤（未选类型）');
        for (const type of ['docker_build', 'render_template', 'build']) {
            const s = await open(page, 'Promise.resolve(showCreateStepDefModal())', `
                const sel = document.querySelector('#createStepDefForm [name="stepType"]');
                sel.value = ${JSON.stringify(type)};
                await onStepDefTypeChange(sel);`);
            expectWidth(s, 720, 'modal-ml', '新建步骤（' + type + '）');
        }
        assert.deepStrictEqual(page.errors(), []);
    });

    test('编辑步骤：ml 档 720', async page => {
        expectWidth(await open(page, 'editStepDef(9)'), 720, 'modal-ml', '编辑步骤');
        assert.deepStrictEqual(page.errors(), []);
    });

    test('同页其他弹窗不变：流水线模版仍是 800、无档位类', async page => {
        expectWidth(await open(page, 'showAddPipelineModal()'), 800, '', '新建流水线模版');
    });
});
