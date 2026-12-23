'use strict';
/**
 * 工作视图的回滚弹窗：
 * - 取不到任务详情（不知道是不是生产环境）时不能继续回滚；
 * - 请求体的 confirmed 只在生产环境、勾选了确认框时为 true（后端对生产环境要求它为 true）；
 * - 「确认回滚」请求进行中时再点不重复提交。
 * fixture：fixtures/pipeline-run-button.html（真实的 i18n、core.js、utils.js、ui.js、modules/pipeline.js，fetch 在用例里换成桩）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const CANDIDATES = [
    { jobId: 3, imageTag: 'v1.0.1', imageFullName: 'reg/prod/svc:v1.0.1', current: false },
    { jobId: 4, imageTag: 'v1.0.2', imageFullName: 'reg/prod/svc:v1.0.2', current: true }
];

/**
 * 换掉 fetch：按地址返回 routes 里的 JSON；数字表示返回该状态码；写请求记到 window.__writes。
 * window.__holdWrites 为 true 时写请求先挂起，调用 window.__releaseWrites() 再一起返回。
 * 回滚成功后的刷新列表、轮询换成空函数；notify 的文字记到 window.__toasts。
 */
async function stub(page, routes) {
    await page.eval(`(() => {
        const routes = ${JSON.stringify(routes)};
        window.__writes = [];
        window.__toasts = [];
        window.__held = [];
        window.__releaseWrites = () => { window.__held.splice(0).forEach(fn => fn()); return true; };
        window.notify = (msg) => { window.__toasts.push(String(msg)); };
        window.loadPipelineJobsView = async () => {};
        window.startPipelineListPolling = () => {};
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            if (method !== 'GET') {
                window.__writes.push({ url: String(url), method, body: opts.body ? JSON.parse(opts.body) : null });
                const ok = () => new Response('{}', { status: 200 });
                if (!window.__holdWrites) return Promise.resolve(ok());
                return new Promise(resolve => { window.__held.push(() => resolve(ok())); });
            }
            const body = routes[String(url)];
            if (typeof body === 'number') return Promise.resolve(new Response('{"message":"接口出错"}', { status: body }));
            if (body === undefined) return new Promise(() => {});
            return Promise.resolve(new Response(JSON.stringify(body), { status: 200 }));
        };
        return true;
    })()`);
}

async function openRollback(page, job) {
    await stub(page, {
        '/api/pipeline-run/5': job,
        '/api/pipeline-run/5/rollback-candidates': CANDIDATES
    });
    await page.eval(`showPipelineRollbackModal(5).then(() => true)`);
}

const confirmButton = `#pipelineRollbackBox button[onclick*="submitPipelineRollback"]`;

suite('工作视图：回滚弹窗', '/__test__/core/pipeline-run-button.html', ({ test }) => {
    test('取不到任务详情：提示加载失败，不显示确认回滚按钮', async page => {
        await openRollback(page, 500);
        const state = await page.eval(`({
            button: !!document.querySelector(${JSON.stringify(confirmButton)}),
            text: document.getElementById('pipelineRollbackBox').textContent.trim()
        })`);
        assert.deepStrictEqual(state, { button: false, text: await page.eval(`t('pipeline.rollback.jobLoadFailed')`) });
        assert.deepStrictEqual(page.errors(), []);
    });

    test('非生产环境：确认回滚时 confirmed 为 false', async page => {
        await openRollback(page, { id: 5, prodEnv: false, serviceName: 'svc', envName: 'test' });
        await page.eval(`submitPipelineRollback().then(() => true)`);
        assert.deepStrictEqual(await page.eval('window.__writes'), [{
            url: '/api/pipeline-run/5/rollback', method: 'POST', body: { sourceJobId: 3, confirmed: false }
        }]);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('生产环境勾选确认后回滚：confirmed 为 true', async page => {
        await openRollback(page, { id: 5, prodEnv: true, serviceName: 'svc', envName: 'prod' });
        await page.eval(`(document.getElementById('pipelineRollbackConfirmProd').checked = true, true)`);
        await page.eval(`submitPipelineRollback().then(() => true)`);
        assert.deepStrictEqual(await page.eval('window.__writes'), [{
            url: '/api/pipeline-run/5/rollback', method: 'POST', body: { sourceJobId: 3, confirmed: true }
        }]);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('生产环境不勾选确认：提示勾选，不发请求', async page => {
        await openRollback(page, { id: 5, prodEnv: true, serviceName: 'svc', envName: 'prod' });
        await page.eval(`submitPipelineRollback().then(() => true)`);
        assert.deepStrictEqual(await page.eval('window.__writes'), []);
        assert.deepStrictEqual(await page.eval('window.__toasts'), [await page.eval(`t('pipeline.rollback.prodConfirmRequired')`)]);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('连点两次「确认回滚」：只发一次请求，进行中按钮禁用', async page => {
        await openRollback(page, { id: 5, prodEnv: false, serviceName: 'svc', envName: 'test' });
        await page.eval(`(window.__holdWrites = true, true)`);
        await page.click(confirmButton);
        await page.click(confirmButton);
        await page.waitFor('window.__writes.length > 0');
        const during = await page.eval(`(() => {
            const btn = document.querySelector(${JSON.stringify(confirmButton)});
            return { writes: window.__writes.length, disabled: btn.disabled, busy: btn.getAttribute('aria-busy') };
        })()`);
        assert.deepStrictEqual(during, { writes: 1, disabled: true, busy: 'true' });
        await page.eval('window.__releaseWrites()');
        await page.waitFor(`!document.querySelector('#pipelineRollbackBox')`);
        assert.strictEqual(await page.eval('window.__writes.length'), 1);
        assert.deepStrictEqual(page.errors(), []);
    });
});
