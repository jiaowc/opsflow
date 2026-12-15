'use strict';
/**
 * 环境、服务、节点、步骤定义、模版、组件被引用时，删除接口返回 400 和原因：
 * 删除被拒时提示「删除失败: <后端原因>」（错误样式），不能什么都不显示，也不能只显示「删除失败」。
 * fixture：fixtures/delete-reject.html（真实的 i18n、core.js、utils.js、ui.js 和 6 个页面模块）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const REASON = '被流水线「订单服务发布」引用，不能删除';

/** 6 个删除函数和对应的接口 */
const CASES = [
    { name: '环境', call: 'deleteEnv(7)', url: '/api/env/7' },
    { name: '服务', call: 'deleteService(7)', url: '/api/service/7' },
    { name: '节点', call: 'deleteNode(7)', url: '/api/node/7' },
    { name: '步骤定义', call: 'deleteStepDef(7)', url: '/api/pipeline-step-def/7' },
    { name: '模版', call: "deletePipelineTemplate(7, 'dockerfile')", url: '/api/pipeline-template/7' },
    { name: '组件', call: 'deleteComponent(7)', url: '/api/component/7' }
];

/** 确认框直接确认；DELETE 按给定状态码和响应体应答；记录 notify；刷新列表类函数换成空函数 */
async function stub(page, status, body) {
    await page.eval(`(() => {
        window.__deletes = [];
        window.__toasts = [];
        window.confirmDialog = () => Promise.resolve(true);
        window.notify = (message, type) => { window.__toasts.push({ message: String(message), type: type || null }); };
        ['loadEnvironments', 'loadEnvs', 'loadServices', 'loadServicesForSelect', 'loadNodes', 'loadNodesForSelect',
         'refreshGlobalNodes', 'loadStepDefs', 'reloadTemplateList', 'loadComponents'].forEach(n => { window[n] = () => Promise.resolve(); });
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            if (method !== 'DELETE') return new Promise(() => {});
            window.__deletes.push(String(url));
            return Promise.resolve(new Response(${JSON.stringify(body)}, { status: ${status} }));
        };
        return true;
    })()`);
}

async function run(page, call) {
    await page.eval(`(async () => { await ${call}; return true; })()`);
    return page.eval('({ deletes: window.__deletes, toasts: window.__toasts })');
}

suite('删除被拒时显示后端原因', '/__test__/core/delete-reject.html', ({ test }) => {
    for (const c of CASES) {
        test(`${c.name}：删除返回 400 时提示「删除失败: 原因」，错误样式`, async page => {
            await stub(page, 400, JSON.stringify({ success: false, message: REASON }));
            const expected = (await page.eval(`t('common.deleteFailed')`)) + ': ' + REASON;
            const result = await run(page, c.call);
            assert.deepStrictEqual(result.deletes, [c.url]);
            assert.deepStrictEqual(result.toasts, [{ message: expected, type: 'error' }]);
            assert.deepStrictEqual(page.errors(), []);
        });
    }

    test('响应体不是 JSON 时照原文显示', async page => {
        await stub(page, 400, '环境下还有实例');
        const expected = (await page.eval(`t('common.deleteFailed')`)) + ': 环境下还有实例';
        const result = await run(page, 'deleteEnv(7)');
        assert.deepStrictEqual(result.toasts, [{ message: expected, type: 'error' }]);
    });

    test('对照：删除成功照常提示「删除成功」', async page => {
        await stub(page, 200, '{"success":true}');
        const expected = await page.eval(`t('common.deleteOk')`);
        const result = await run(page, 'deleteService(7)');
        assert.deepStrictEqual(result.toasts.map(x => x.message), [expected]);
        assert.deepStrictEqual(page.errors(), []);
    });
});
