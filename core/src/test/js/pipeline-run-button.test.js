'use strict';
/**
 * 工作视图 Run / 重试按钮：没有该服务操作权限（operable=false）时，上线任务创建的 CD Job 也要禁用（BC-03）。
 * fixture：fixtures/pipeline-run-button.html（真实的 i18n、core.js、utils.js、ui.js、modules/pipeline.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 以只有 pipeline:run 权限的用户身份，计算按钮是否禁用和悬停提示 */
function runButton(page, job) {
    return page.eval(`(() => {
        currentUser = { authenticated: true, permissions: ['pipeline:view', 'pipeline:run'] };
        const job = ${JSON.stringify(job)};
        return { disabled: isPipelineRunDisabled(job), title: getPipelineRunButtonTitle(job) };
    })()`);
}

suite('工作视图：Run 按钮', '/__test__/core/pipeline-run-button.html', ({ test }) => {
    test('上线任务的 CD Job 可重试但没有操作权限时禁用，并提示无操作权限', async page => {
        const state = await runButton(page, { id: 40, managedJob: true, retryable: true, operable: false, status: 'FAILED' });
        assert.strictEqual(state.disabled, true);
        assert.strictEqual(state.title, await page.eval(`t('pipeline.msg.notOperable')`));
    });

    test('上线任务的 CD Job 可重试且有操作权限时可点', async page => {
        const state = await runButton(page, { id: 40, managedJob: true, retryable: true, operable: true, status: 'FAILED' });
        assert.strictEqual(state.disabled, false);
    });

    test('普通流水线没有操作权限时禁用（原有行为）', async page => {
        const state = await runButton(page, { id: 41, managedJob: false, operable: false, status: 'SUCCESS' });
        assert.strictEqual(state.disabled, true);
    });
});
