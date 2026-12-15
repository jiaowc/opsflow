'use strict';
/**
 * 在原记录上从某一步重新运行（前端入口）：
 * - 入口在阶段日志弹窗里：看哪一步的日志，就在哪一步上点「重试」，确认后才提交；
 *   按钮是小号主色按钮（btn-primary btn-sm），和状态行同一行、排在最后（靠右）；不能重试时禁用（全局禁用样式为灰色）；
 * - 不能从这一步开始时按钮置灰并写明原因；整条记录不能重新运行时也置灰并写明原因；
 * - 记录还在执行、或没有 pipeline:run 权限时不显示按钮；
 * - 列表「更多」菜单和构建历史卡片上不再有重跑入口，重新运行过的构建卡片仍标出次数；
 * - 请求进行中再点不重复提交。
 * fixture：fixtures/pipeline-run-button.html（真实的 i18n、core.js、utils.js、ui.js、modules/pipeline.js，fetch 在用例里换成桩）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const JOB = { id: 11, serviceId: 3, envId: 5, pipelineTemplateId: 8, taskName: 'order-dev', serviceName: 'order',
    envName: 'dev', branch: 'main', gitType: 'branch', editable: true, deletable: true, operable: true, building: false,
    latestBuildStatus: 'FAILED', latestBuildId: 90 };

const OPTIONS = {
    retryCount: 1, retryable: true, running: false, defaultStep: 3,
    steps: [
        { order: 1, stageId: 301, name: '清理空间', status: 'SUCCESS', retryable: true },
        { order: 2, stageId: 302, name: '拉取代码', status: 'SUCCESS', retryable: true },
        { order: 3, stageId: 303, name: '上传镜像', status: 'FAILURE', retryable: true },
        { order: 4, stageId: 304, name: '开始部署', status: 'PENDING', retryable: false, reason: '第 3 步「上传镜像」没有成功，只能从这一步或更早的步骤重新运行' }
    ]
};

async function stub(page, routes) {
    await page.eval(`(() => {
        const routes = ${JSON.stringify(routes)};
        window.canPipeline = () => !window.__noRun;
        window.__confirm = true;
        window.__asked = [];
        window.confirmDialog = (msg) => { window.__asked.push(String(msg)); return Promise.resolve(window.__confirm); };
        window.hasPermission = () => true;
        window.canManagePipelineViews = () => true;
        window.__writes = [];
        window.__toasts = [];
        window.__held = [];
        window.__calls = [];
        window.__releaseWrites = () => { window.__held.splice(0).forEach(fn => fn()); return true; };
        window.notify = (msg) => { window.__toasts.push(String(msg)); };
        window.loadPipelineJobsView = async () => {};
        window.startPipelineListPolling = () => {};
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            window.__gets = window.__gets || [];
            if (method === 'GET') window.__gets.push(String(url));
            if (method !== 'GET') {
                window.__writes.push({ url: String(url), method, body: opts.body ? JSON.parse(opts.body) : null });
                const ok = () => new Response('{"jobId":90}', { status: 200 });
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

const render = (page, jobs) => page.eval(`(() => {
    renderPipelineJobsTable({ items: ${JSON.stringify(jobs)}, total: ${jobs.length}, page: 1, totalPages: 1 }, document.getElementById('pipelineJobsView'));
    return true;
})()`);

const menuItem = (page, text) => page.eval(`(() => {
    document.querySelector('#pipelineJobsView tr[data-job-id="11"] .row-more').click();
    const item = [...document.querySelectorAll('.row-menu .row-menu-item')].find(i => i.querySelector('span').textContent === ${JSON.stringify(text)});
    const state = item ? { disabled: item.getAttribute('aria-disabled') === 'true' } : null;
    closeRowActionMenu(false);
    return state;
})()`);

const LOG = { running: false, status: 'FAILURE', log: 'unauthorized\n', nextOffset: 13, size: 13, eof: true };
const logUrl = stageId => `/api/pipeline-run/90/stage/${stageId}/log?offset=0`;

const openLog = (page, stageId, name) => page.eval(`showPipelineStageLog(90, ${stageId}, ${JSON.stringify(name)}, 11).then(() => true)`);

const readBar = page => page.eval(`(() => {
    stopPipelineStageLogPolling();
    const bar = document.getElementById('pipelineStageLogRetry');
    const btn = bar && bar.querySelector('.pipeline-stage-retry-btn');
    const head = document.querySelector('.pipeline-stage-log-head');
    return {
        button: btn ? { text: btn.textContent.trim(), disabled: btn.disabled } : null,
        style: btn ? {
            primarySmall: btn.classList.contains('btn-primary') && btn.classList.contains('btn-sm'),
            sameRowAsMeta: !!head && head.contains(bar) && head.contains(document.getElementById('pipelineStageLogMeta')),
            rightOfMeta: !!head && head.firstElementChild.id === 'pipelineStageLogMeta' && head.lastElementChild === bar && bar.lastElementChild === btn,
            title: btn.getAttribute('title')
        } : null,
        reason: ((bar && bar.querySelector('.pipeline-stage-retry-reason')) || {}).textContent || null
    };
})()`);

suite('流水线：从某一步重新运行', '/__test__/core/pipeline-run-button.html', ({ test }) => {
    test('列表「更多」菜单和构建历史卡片上没有重跑入口；重新运行过的构建卡片仍标出次数', async page => {
        await stub(page, {});
        await render(page, [JOB]);
        const labels = await page.eval(`(() => {
            document.querySelector('#pipelineJobsView tr[data-job-id="11"] .row-more').click();
            const list = [...document.querySelectorAll('.row-menu .row-menu-item span')].map(s => s.textContent);
            closeRowActionMenu(false);
            return list;
        })()`);
        assert.deepStrictEqual(labels, [await page.eval(`t('pipeline.instances.button')`), await page.eval(`t('common.delete')`)]);

        const html = await page.eval(`renderPipelineStageViewHtml({ buildHistory: [
            { jobId: 90, jobNumber: 'B-90', status: 'FAILED', building: false, retryCount: 2, stages: [] }
        ] })`);
        await page.eval(`(document.getElementById('pipelineJobsView').innerHTML = ${JSON.stringify(html)}, true)`);
        const card = await page.eval(`(() => {
            const card = document.querySelector('.pipeline-build-card[data-job-id="90"]');
            return { button: !!card.querySelector('.pipeline-build-retry-btn'), tag: (card.querySelector('.pipeline-build-retry-tag') || {}).textContent };
        })()`);
        assert.deepStrictEqual(card, { button: false, tag: await page.eval(`t('pipeline.retry.count', { n: 2 })`) });
        await page.eval('(stopPipelineListPolling(), true)');
        assert.deepStrictEqual(page.errors(), []);
    });

    test('阶段日志弹窗：能从这一步开始时显示按钮，确认后按这一步提交；取消不提交', async page => {
        await stub(page, { [logUrl(303)]: LOG, '/api/pipeline-run/90/retry-options': OPTIONS });
        await openLog(page, 303, '上传镜像');
        const bar = await readBar(page);
        assert.strictEqual(await page.eval(`t('pipeline.retry.button')`), '重试');
        assert.deepStrictEqual(bar, {
            button: { text: '重试', disabled: false },
            style: { primarySmall: true, sameRowAsMeta: true, rightOfMeta: true, title: await page.eval(`t('pipeline.retry.buttonHint')`) },
            reason: null
        });

        await page.eval(`(window.__confirm = false, true)`);
        await page.eval(`retryPipelineFromStage().then(() => true)`);
        assert.deepStrictEqual(await page.eval('window.__writes'), []);
        assert.deepStrictEqual(await page.eval('window.__asked'), [await page.eval(`t('pipeline.retry.confirmStep', { order: 3, name: '上传镜像' })`)]);

        await page.eval(`(window.__confirm = true, true)`);
        await page.eval(`retryPipelineFromStage().then(() => true)`);
        assert.deepStrictEqual(await page.eval('window.__writes'), [{
            url: '/api/pipeline-run/90/retry', method: 'POST', body: { fromStep: 3 }
        }]);
        assert.deepStrictEqual(await page.eval('window.__toasts'), [await page.eval(`t('pipeline.retry.started', { order: 3 })`)]);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('不能从这一步开始：按钮置灰并写明原因', async page => {
        await stub(page, { [logUrl(304)]: Object.assign({}, LOG, { status: 'PENDING' }), '/api/pipeline-run/90/retry-options': OPTIONS });
        await openLog(page, 304, '开始部署');
        const bar = await readBar(page);
        assert.deepStrictEqual({ button: bar.button, reason: bar.reason, title: bar.style.title }, {
            button: { text: '重试', disabled: true }, reason: OPTIONS.steps[3].reason, title: OPTIONS.steps[3].reason
        });
        // 灰色由全局禁用按钮样式负责（fixture 不加载 style.css，颜色和左右位置靠截图核对）
        await page.eval(`retryPipelineFromStage().then(() => true)`);
        assert.deepStrictEqual(await page.eval('window.__writes'), []);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('整条记录不能重新运行：按钮置灰并写明原因', async page => {
        await stub(page, { [logUrl(303)]: LOG, '/api/pipeline-run/90/retry-options':
            { retryCount: 0, retryable: false, running: false, blockedReason: '回滚记录不支持从某一步重新运行', steps: [] } });
        await openLog(page, 303, '上传镜像');
        const bar = await readBar(page);
        assert.deepStrictEqual({ button: bar.button, reason: bar.reason }, {
            button: { text: '重试', disabled: true }, reason: '回滚记录不支持从某一步重新运行'
        });
        assert.deepStrictEqual(page.errors(), []);
    });

    test('记录还在执行、或没有运行权限：不显示按钮', async page => {
        await stub(page, { [logUrl(303)]: LOG, '/api/pipeline-run/90/retry-options':
            { retryCount: 0, retryable: false, running: true, blockedReason: '任务正在执行或排队中，结束后才能重新运行', steps: [] } });
        await openLog(page, 303, '上传镜像');
        assert.deepStrictEqual(await readBar(page), { button: null, style: null, reason: null });

        await page.eval(`(window.__noRun = true, window.__gets = [], true)`);
        await openLog(page, 303, '上传镜像');
        assert.deepStrictEqual(await readBar(page), { button: null, style: null, reason: null });
        assert.ok(!(await page.eval('window.__gets')).some(u => u.includes('retry-options')), '没有权限时不查询');
        assert.deepStrictEqual(page.errors(), []);
    });

    test('确认请求进行中再点不重复提交', async page => {
        await stub(page, { [logUrl(303)]: LOG, '/api/pipeline-run/90/retry-options': OPTIONS });
        await openLog(page, 303, '上传镜像');
        await page.eval(`(window.__holdWrites = true, window.__p1 = retryPipelineFromStage(), window.__p2 = retryPipelineFromStage(), true)`);
        await page.eval(`new Promise(r => setTimeout(r, 50)).then(() => (window.__releaseWrites(), Promise.all([window.__p1, window.__p2]))).then(() => true)`);
        assert.strictEqual((await page.eval('window.__writes')).length, 1);
        assert.deepStrictEqual(page.errors(), []);
    });
});
