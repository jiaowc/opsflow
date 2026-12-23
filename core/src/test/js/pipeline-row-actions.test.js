'use strict';
/**
 * 工作视图列表的行操作（界面改版第 ① 批，待定 2、4）：
 * - 行内只留 运行 / 回滚 / 编辑，「实例」和「删除」进「更多」菜单（删除红字，点了仍调 deletePipelineTask）；
 * - 运行按钮是主按钮 btn-primary（紫色表示主要操作，绿色只表示成功），不再是 btn-success；
 * - 轮询局部刷新时运行按钮和「更多」菜单里的删除项可用状态跟着任务状态变。
 * fixture：fixtures/pipeline-run-button.html（真实的 i18n、core.js、utils.js、ui.js、pipeline.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const JOB = { id: 11, serviceId: 3, envId: 5, pipelineTemplateId: 8, taskName: 'order-dev', serviceName: 'order',
    envName: 'dev', branch: 'main', gitType: 'branch', editable: true, deletable: true, operable: true, building: false,
    latestBuildStatus: 'SUCCESS', latestBuildId: 90 };

const setup = page => page.eval(`(() => {
    window.canPipeline = () => true;
    window.hasPermission = () => true;
    window.canManagePipelineViews = () => true;
    window.fetch = () => new Promise(() => {});
    window.__calls = [];
    window.deletePipelineTask = (...a) => window.__calls.push(['deletePipelineTask'].concat(a));
    window.showServiceInstances = (...a) => window.__calls.push(['showServiceInstances'].concat(a));
    return true;
})()`);
const render = (page, jobs, fn = 'renderPipelineJobsTable') => page.eval(`(() => {
    ${fn}({ items: ${JSON.stringify(jobs)}, total: ${jobs.length}, page: 1, totalPages: 1 }, document.getElementById('pipelineJobsView'));
    return true;
})()`);
/** 行内按钮、⋯ 菜单项（打开后读完关上） */
const readRow = page => page.eval(`(() => {
    const tr = document.querySelector('#pipelineJobsView tr[data-job-id="11"]');
    const inline = [...tr.querySelectorAll('.pipeline-col-actions button:not(.row-more)')].map(b => ({ text: b.textContent.trim(), cls: b.className, disabled: b.disabled }));
    const more = tr.querySelector('.row-more');
    let items = [];
    if (more) {
        more.click();
        items = [...document.querySelectorAll('.row-menu .row-menu-item')].map(i => ({
            text: i.querySelector('span').textContent, danger: i.classList.contains('is-danger'), disabled: i.getAttribute('aria-disabled') === 'true'
        }));
        closeRowActionMenu(false);
    }
    return { inline, items };
})()`);
const clickMenuItem = (page, text) => page.eval(`(() => {
    document.querySelector('#pipelineJobsView tr[data-job-id="11"] .row-more').click();
    const item = [...document.querySelectorAll('.row-menu .row-menu-item')].find(i => i.querySelector('span').textContent === ${JSON.stringify(text)});
    item.click();
    return window.__calls;
})()`);

suite('工作视图列表的行操作', '/__test__/core/pipeline-run-button.html', ({ test }) => {
    test('行内只有 运行 / 回滚 / 编辑，运行是主按钮；「更多」里是 实例 和红字 删除', async page => {
        await setup(page);
        await render(page, [JOB]);
        const r = await readRow(page);
        const labels = await page.eval(`[getPipelineRunButtonLabel(${JSON.stringify(JOB)}), t('pipeline.rollback.button'), t('common.edit'), t('pipeline.instances.button'), t('common.delete')]`);
        assert.deepStrictEqual(r.inline.map(b => b.text), labels.slice(0, 3));
        const run = r.inline[0];
        assert.ok(/\bbtn-primary\b/.test(run.cls) && !/\bbtn-success\b/.test(run.cls), run.cls);
        assert.ok(r.inline.every(b => !/\bbtn-danger\b/.test(b.cls)), JSON.stringify(r.inline));
        assert.deepStrictEqual(r.items, [
            { text: labels[3], danger: false, disabled: false },
            { text: labels[4], danger: true, disabled: false }
        ]);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('点「更多」里的 实例、删除：参数和原来行内按钮一致（托管任务删最近一次构建）', async page => {
        await setup(page);
        await render(page, [JOB]);
        const labels = await page.eval(`[t('pipeline.instances.button'), t('common.delete')]`);
        await clickMenuItem(page, labels[0]);
        const calls = await clickMenuItem(page, labels[1]);
        assert.deepStrictEqual(calls, [['showServiceInstances', 11, 'order-dev · dev'], ['deletePipelineTask', 11]]);

        await render(page, [Object.assign({}, JOB, { managedJob: true })]);
        await page.eval('(window.__calls = [], true)');
        assert.deepStrictEqual(await clickMenuItem(page, labels[1]), [['deletePipelineTask', 90]]);
    });

    test('轮询局部刷新：任务开始构建后运行按钮禁用、「更多」里的删除置灰；结束后恢复', async page => {
        await setup(page);
        await render(page, [JOB]);
        await render(page, [Object.assign({}, JOB, { building: true, deletable: false, editable: false })], 'patchPipelineJobsTable');
        let r = await readRow(page);
        assert.strictEqual(r.inline[0].disabled, true);
        assert.strictEqual(r.items.find(i => i.danger).disabled, true);
        await render(page, [JOB], 'patchPipelineJobsTable');
        r = await readRow(page);
        assert.strictEqual(r.inline[0].disabled, false);
        assert.strictEqual(r.items.find(i => i.danger).disabled, false);
        await page.eval('(stopPipelineListPolling(), true)');
    });
});
