'use strict';
/**
 * 环境、节点列表：
 * - 接口返回空数组就显示空表，失败就显示「加载失败：原因」，都不能再拿缓存（mockEnvs / mockNodes）里的旧数据充数；
 * - 删除最后一条后列表变空；
 * - 新建、编辑环境失败时显示后端原因，不显示整段 JSON；命名空间格式不对时前端先拦下。
 * fixture：fixtures/delete-reject.html（真实的 i18n、core.js、utils.js 和页面模块）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const OLD_ENV = { id: 7, name: 'old-env', k8sNamespace: 'old', envType: 'nonprod', status: 1 };
const OLD_NODE = { id: 7, name: 'old-node', host: '10.0.0.7', port: 22, status: 1 };

/**
 * routes：{ 'METHOD 地址': [状态码, 响应体] }，没配的请求一直挂起；值为 'throw' 时请求抛网络异常。
 * 记录写请求和 notify；确认框直接确认；mockEnvs / mockNodes 先放一条旧数据。
 */
async function stub(page, routes) {
    await page.eval(`(() => {
        window.__writes = [];
        window.__toasts = [];
        window.confirmDialog = () => Promise.resolve(true);
        window.notify = (message, type) => { window.__toasts.push({ message: String(message), type: type || null }); };
        mockEnvs = [${JSON.stringify(OLD_ENV)}];
        mockNodes = [${JSON.stringify(OLD_NODE)}];
        // 测试桩也加载了 clusters.js：新建、编辑环境弹窗会 await 集群下拉的请求，默认应答空列表，免得一直挂起
        const routes = Object.assign({ 'GET /api/cluster/list': [200, []] }, ${JSON.stringify(routes)});
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            if (method !== 'GET') window.__writes.push(method + ' ' + url);
            const hit = routes[method + ' ' + url];
            // 没配的读请求一直挂起；没配的写请求返回 200，避免改前代码直接提交时用例卡住
            if (hit === undefined) return method === 'GET' ? new Promise(() => {}) : Promise.resolve(new Response('{}', { status: 200 }));
            if (hit === 'throw') return Promise.reject(new Error('网络断开'));
            const body = typeof hit[1] === 'string' ? hit[1] : JSON.stringify(hit[1]);
            return Promise.resolve(new Response(body, { status: hit[0] }));
        };
        document.body.insertAdjacentHTML('beforeend',
            '<table><tbody id="envList"></tbody></table><table><tbody id="nodeList"></tbody></table>');
        return true;
    })()`);
}

function listState(page, id) {
    return page.eval(`(() => {
        const tbody = document.getElementById('${id}');
        const td = tbody.querySelector('td');
        return { text: tbody.textContent.replace(/\\s+/g, ' ').trim(), error: !!(td && td.classList.contains('is-error')) };
    })()`);
}

/** 等所有已经发出的请求处理完（列表刷新是不 await 的） */
function settle(page) {
    return page.eval('new Promise(r => setTimeout(() => r(true), 50))');
}

suite('环境、节点列表的空状态和失败状态', '/__test__/core/delete-reject.html', ({ test }) => {
    test('环境列表返回空数组：显示「暂无环境」，不显示缓存里的旧环境', async page => {
        await stub(page, { 'GET /api/env/list': [200, []] });
        await page.eval('loadEnvironments().then(() => true)');
        const s = await listState(page, 'envList');
        assert.strictEqual(s.text, await page.eval(`t('environments.empty')`));
    });

    test('环境列表接口 500：显示「加载失败：原因」，不显示缓存里的旧环境', async page => {
        await stub(page, { 'GET /api/env/list': [500, { error: '内部错误', message: '数据库不可用' }] });
        await page.eval('loadEnvironments().then(() => true)');
        const s = await listState(page, 'envList');
        assert.strictEqual(s.text, await page.eval(`t('common.loadFailedWith', { reason: '数据库不可用' })`));
        assert.strictEqual(s.error, true);
    });

    test('环境列表请求抛异常：显示「加载失败：原因」', async page => {
        await stub(page, { 'GET /api/env/list': 'throw' });
        await page.eval('loadEnvironments().then(() => true)');
        const s = await listState(page, 'envList');
        assert.strictEqual(s.text, await page.eval(`t('common.loadFailedWith', { reason: '网络断开' })`));
        assert.strictEqual(s.error, true);
    });

    test('删除最后一个环境后：列表为空，缓存也一起更新', async page => {
        await stub(page, { 'DELETE /api/env/7': [200, true], 'GET /api/env/list': [200, []] });
        await page.eval('deleteEnv(7).then(() => true)');
        await settle(page);
        const s = await listState(page, 'envList');
        assert.strictEqual(s.text, await page.eval(`t('environments.empty')`));
        assert.deepStrictEqual(await page.eval('mockEnvs'), []);
    });

    test('节点列表返回空数组 / 500：空表 / 加载失败，都不显示缓存里的旧节点', async page => {
        await stub(page, { 'GET /api/node/list': [200, []] });
        await page.eval('loadNodes().then(() => true)');
        let s = await listState(page, 'nodeList');
        assert.ok(!s.text.includes('old-node'), s.text);
        assert.strictEqual(s.error, false);

        await stub(page, { 'GET /api/node/list': [403, { message: '无权限执行此操作' }] });
        await page.eval('loadNodes().then(() => true)');
        s = await listState(page, 'nodeList');
        assert.strictEqual(s.text, await page.eval(`t('common.loadFailedWith', { reason: '无权限执行此操作' })`));
        assert.strictEqual(s.error, true);
    });

    test('删除最后一个节点后：列表为空', async page => {
        await stub(page, { 'DELETE /api/node/7': [200, true], 'GET /api/node/list': [200, []] });
        await page.eval('deleteNode(7).then(() => true)');
        await settle(page);
        const s = await listState(page, 'nodeList');
        assert.ok(!s.text.includes('old-node'), s.text);
    });
});

suite('新建、编辑环境失败时显示原因', '/__test__/core/delete-reject.html', ({ test }) => {
    async function fillCreate(page, name, namespace) {
        await page.eval(`(async () => {
            await showCreateEnvModal();
            const form = document.getElementById('createEnvForm');
            form.name.value = ${JSON.stringify(name)};
            form.k8sNamespace.value = ${JSON.stringify(namespace)};
            await confirmModal();
            return true;
        })()`);
    }

    test('新建返回 400：提示「创建失败: 原因」，错误样式', async page => {
        await stub(page, { 'POST /api/env/create': [400, { error: '环境名称已存在', message: '环境名称已存在' }] });
        await fillCreate(page, 'dev', 'dev');
        const toasts = await page.eval('window.__toasts');
        assert.deepStrictEqual(toasts, [{ message: (await page.eval(`t('common.createFailed')`)) + ': 环境名称已存在', type: 'error' }]);
    });

    test('命名空间格式不对：前端拦下，不发请求，提示格式要求', async page => {
        await stub(page, {});
        await fillCreate(page, 'dev', 'Prod_NS');
        assert.deepStrictEqual(await page.eval('window.__writes'), []);
        const toasts = await page.eval('window.__toasts');
        assert.deepStrictEqual(toasts, [{ message: await page.eval(`t('environments.msg.namespaceInvalid')`), type: 'error' }]);
        assert.strictEqual(await page.eval(`!!document.getElementById('createEnvForm')`), true);
    });

    test('编辑返回 400（同集群命名空间冲突）：提示里是后端原因，不是整段 JSON', async page => {
        const reason = '集群「local-kind」的命名空间「prod」已被生产环境「prod」使用，非生产环境不能共用';
        await stub(page, {
            'GET /api/env/7': [200, OLD_ENV],
            'PUT /api/env/7': [400, { error: reason, message: reason }]
        });
        await page.eval(`(async () => {
            await editEnv(7);
            document.getElementById('editEnvForm').k8sNamespace.value = 'prod';
            await confirmModal();
            return true;
        })()`);
        const toasts = await page.eval('window.__toasts');
        assert.deepStrictEqual(toasts, [{ message: (await page.eval(`t('common.updateFailed')`)) + ': ' + reason, type: 'error' }]);
    });
});
