'use strict';
/**
 * 上线任务建的流水线任务（managedJob）：回滚按钮和普通任务一样按权限和 rollbackable 判断，
 * 不再固定置灰、提示「请在上线任务里处理」（生产环境能不能回滚由后端生产部署策略决定）。
 * fixture：fixtures/pipeline-run-button.html。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const JOB = { id: 39, managedJob: true, prodEnv: true, rollbackable: true, building: false, operable: true, status: 'SUCCESS' };

suite('流水线：上线任务建的任务也能回滚', '/__test__/core/pipeline-run-button.html', ({ test }) => {
    test('有回滚权限、rollbackable=true：按钮可用，提示和普通任务一样', async page => {
        const state = await page.eval(`(() => {
            window.hasPermission = () => true;
            const job = ${JSON.stringify(JOB)};
            return { can: canRollbackPipelineJob(job), title: getPipelineRollbackButtonTitle(job), hint: t('pipeline.rollback.hint') };
        })()`);
        assert.strictEqual(state.can, true);
        assert.strictEqual(state.title, state.hint);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('后端判断不可回滚（rollbackable=false）：按钮置灰，提示「暂无可回滚版本」类的通用文案', async page => {
        const state = await page.eval(`(() => {
            window.hasPermission = () => true;
            const job = Object.assign(${JSON.stringify(JOB)}, { rollbackable: false });
            return { can: canRollbackPipelineJob(job), title: getPipelineRollbackButtonTitle(job), unavailable: t('pipeline.rollback.unavailable') };
        })()`);
        assert.strictEqual(state.can, false);
        assert.strictEqual(state.title, state.unavailable);
        assert.deepStrictEqual(page.errors(), []);
    });
});
