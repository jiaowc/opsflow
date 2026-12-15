'use strict';
/**
 * 阶段日志弹窗的标题：步骤名称按文本显示，不能被当成 HTML 解析（UF-04）。
 * fixture：fixtures/pipeline-stage-log.html（真实的 i18n、core.js、utils.js、ui.js、modules/pipeline.js，fetch 一直挂起）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const PAYLOAD = '<img src="x" onerror="window.__xss = 1">';

/** 打开阶段日志弹窗后的标题：文本、里面有没有元素、注入的脚本有没有执行 */
async function titleState(page) {
    // 注入的 img 加载失败后才会触发 onerror，等它的 error 事件过去（没有 img 时直接返回）
    await page.eval(`new Promise(resolve => {
        const img = document.querySelector('#modalContainer .modal-header img');
        if (!img) return resolve(true);
        img.addEventListener('error', () => setTimeout(() => resolve(true), 0));
        setTimeout(() => resolve(true), 1000);
    })`);
    return page.eval(`(() => {
        const h3 = document.querySelector('#modalContainer .modal-header h3');
        return {
            text: h3 ? h3.textContent : null,
            elements: h3 ? h3.children.length : null,
            xss: window.__xss === undefined ? null : window.__xss
        };
    })()`);
}

suite('流水线：阶段日志弹窗标题', '/__test__/core/pipeline-stage-log.html', ({ test }) => {
    test('直接调用：步骤名称里的 HTML 按文本显示，不执行', async page => {
        await page.eval(`(showPipelineStageLog('1', '2', ${JSON.stringify(PAYLOAD)}), true)`);
        await page.waitFor(`!!document.querySelector('#modalContainer .modal-header h3')`);
        const prefix = await page.eval(`t('pipeline.stage.logTitle')`);
        assert.deepStrictEqual(await titleState(page), { text: `${prefix} - ${PAYLOAD}`, elements: 0, xss: null });
        assert.deepStrictEqual(page.errors(), []);
    });

    test('点击阶段条：从 data-stage-name 读回的名称同样按文本显示', async page => {
        await page.eval(`(() => {
            document.getElementById('pipelineJobsView').innerHTML =
                renderMiniStagesForJob({ id: '1', latestStages: [{ id: '2', name: ${JSON.stringify(PAYLOAD)}, status: 'SUCCESS', durationText: '1s' }] });
            bindPipelineJobsViewDelegation();
            return true;
        })()`);
        await page.click('[data-pipeline-action="stage-log"]');
        await page.waitFor(`!!document.querySelector('#modalContainer .modal-header h3')`);
        const prefix = await page.eval(`t('pipeline.stage.logTitle')`);
        assert.deepStrictEqual(await titleState(page), { text: `${prefix} - ${PAYLOAD}`, elements: 0, xss: null });
        assert.deepStrictEqual(page.errors(), []);
    });

    test('普通名称里的 & 原样显示，没有被转义两次', async page => {
        await page.eval(`(showPipelineStageLog('1', '2', '构建 & 测试'), true)`);
        await page.waitFor(`!!document.querySelector('#modalContainer .modal-header h3')`);
        const prefix = await page.eval(`t('pipeline.stage.logTitle')`);
        assert.deepStrictEqual(await titleState(page), { text: `${prefix} - 构建 & 测试`, elements: 0, xss: null });
        assert.deepStrictEqual(page.errors(), []);
    });
});
