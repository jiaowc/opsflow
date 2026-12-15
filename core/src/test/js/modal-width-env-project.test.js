'use strict';
/**
 * 环境、项目弹窗定宽 640（md 档），与服务弹窗一样宽：
 * - 新建、编辑环境：md 档 640，单列（不用 .form-grid）；
 * - 新建、编辑项目（共用 showProjectFormModal）：md 档 640，单列；
 * - 项目成员弹窗不变，仍是公共 .modal 的 800、不带档位类。
 * fixture：fixtures/delete-reject.html（环境）、fixtures/modal-layout.html（项目），测试浏览器窗口 1280 宽。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 换掉 fetch：GET 按地址前缀（最长匹配）应答，没登记的返回空数组；写请求一律不发出 */
async function stub(page) {
    await page.eval(`(() => {
        currentUser = { authenticated: true, username: 'admin', permissions: ['*'] };
        window.hasPermission = () => true;
        window.notify = () => {};
        const answers = {
            '/api/cluster/list': [{ id: 4, name: 'prod-k8s', server: 'https://10.0.0.10:6443' }],
            '/api/env/5': { id: 5, name: 'prod', envType: 'prod', clusterId: 4, k8sNamespace: 'shop-prod', status: 1 },
            '/api/project/list': [{ id: 1, name: 'shop', code: 'shop', description: '商城', ownerUserId: 1, myRole: 'ADMIN' }],
            '/api/project/user-options': [{ id: 1, name: '张三' }],
            '/api/project/1/members': [{ userId: 1, name: '张三', role: 'ADMIN' }]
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

/** 打开弹窗，返回弹窗宽度、视口宽度、档位类、表单里有没有 .form-grid */
async function open(page, script) {
    await stub(page);
    return page.eval(`(async () => {
        document.getElementById('modalContainer').innerHTML = '';
        await (${script});
        await new Promise(r => setTimeout(r, 200));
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

suite('环境弹窗定宽 640', '/__test__/core/delete-reject.html', ({ test }) => {
    test('新建、编辑环境：md 档 640，单列', async page => {
        expectWidth(await open(page, 'showCreateEnvModal()'), 640, 'modal-md', '新建环境');
        expectWidth(await open(page, 'editEnv(5)'), 640, 'modal-md', '编辑环境');
        assert.deepStrictEqual(page.errors(), []);
    });
});

suite('项目弹窗定宽 640', '/__test__/core/modal-layout.html', ({ test }) => {
    test('新建、编辑项目：md 档 640，单列', async page => {
        expectWidth(await open(page, 'showProjectFormModal()'), 640, 'modal-md', '新建项目');
        expectWidth(await open(page, 'showProjectFormModal(1)'), 640, 'modal-md', '编辑项目');
        assert.deepStrictEqual(page.errors(), []);
    });

    test('项目成员弹窗不变：仍是 800、无档位类', async page => {
        expectWidth(await open(page, 'showProjectMembersModal(1)'), 800, '', '项目成员');
        assert.deepStrictEqual(page.errors(), []);
    });
});
