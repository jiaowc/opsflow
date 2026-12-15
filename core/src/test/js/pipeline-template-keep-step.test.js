'use strict';
/**
 * 编辑流水线模版：步骤引用的步骤定义已停用、已不存在，或旧数据只有 stepType 找不到定义时，不能在保存时悄悄删掉这一步。
 * - 已停用：保留原值并标「（已停用）」，照常保存（运行时不看步骤定义的状态）。
 * - 已不存在：标「（已不存在）」，保存时拦下并提示第几步（照原值保存运行时一定失败）。
 * - 没选步骤定义的空行：保存时拦下并提示第几步，不再悄悄丢掉。
 * fixture：fixtures/pipeline-step-editor.html（真实的 i18n、core.js、utils.js、ui.js、modules/step-def.js、modules/system.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 步骤定义缓存：1 启用、2 已停用（同为第一个 CI 步骤类型）；记录 notify */
async function setup(page) {
    return page.eval(`(() => {
        window.__toasts = [];
        window.notify = (message) => { window.__toasts.push(String(message)); };
        const type = PIPELINE_CI_STEP_TYPE_KEYS[0];
        pipelineStepDefCache = [
            { id: 1, name: '构建', phase: 'ci', stepType: type, status: 1 },
            { id: 2, name: '旧构建', phase: 'ci', stepType: type, status: 0 }
        ];
        window.pipelineStepDefCache = pipelineStepDefCache;
        return type;
    })()`);
}

/** 加载模版里的步骤，返回每一行下拉框选中项的值和文字 */
async function load(page, steps) {
    return page.eval(`(async () => {
        await loadPipelineStepsFromConfig(${JSON.stringify(steps)});
        return Array.from(document.querySelectorAll('#pipelineCiStepsContainer select[name^="stepTemplateId_"], #pipelineCdStepsContainer select[name^="stepTemplateId_"]')).map(s => {
            const o = s.options[s.selectedIndex];
            return { value: s.value, text: o ? o.textContent.trim() : null };
        });
    })()`);
}

const t = (page, key, params) => page.eval(`t(${JSON.stringify(key)}, ${JSON.stringify(params || {})})`);

suite('编辑流水线模版保留引用了停用或不存在步骤定义的步骤', '/__test__/core/pipeline-step-editor.html', ({ test }) => {
    test('引用已停用的步骤定义：仍选中原定义并标「已停用」，保存时保留这一步', async page => {
        await setup(page);
        const rows = await load(page, [{ stepTemplateId: 2, order: 1 }]);
        assert.strictEqual(rows.length, 1);
        assert.strictEqual(rows[0].value, '2');
        assert.ok(rows[0].text.startsWith('旧构建') && rows[0].text.endsWith('（已停用）'), rows[0].text);
        const steps = await page.eval('collectPipelineSteps()');
        assert.deepStrictEqual(steps.map(s => s.stepTemplateId), [2]);
        assert.deepStrictEqual(await page.eval('window.__toasts'), []);
    });

    test('引用已不存在的步骤定义：标「已不存在」，保存时拦下并提示第几步', async page => {
        await setup(page);
        const rows = await load(page, [{ stepTemplateId: 1, order: 1 }, { stepTemplateId: 99, order: 2 }]);
        assert.deepStrictEqual(rows.map(r => r.text.endsWith('（已不存在）')), [false, true]);
        assert.strictEqual(await page.eval(`collectPipelineFormData(document.createElement('form'))`), null);
        assert.deepStrictEqual(await page.eval('window.__toasts'), [await t(page, 'system.pipeline.msg.stepDefMissing', { n: 2 })]);
    });

    test('旧数据只有 stepType、找不到步骤定义：表单里有这一行，保存时拦下', async page => {
        await setup(page);
        const rows2 = await page.eval(`(async () => {
            const type = PIPELINE_CI_STEP_TYPE_KEYS.find(k => !pipelineStepDefCache.some(d => d.stepType === k));
            await loadPipelineStepsFromConfig([{ stepType: type, order: 1 }]);
            const s = document.querySelector('#pipelineCiStepsContainer select[name^="stepTemplateId_"]');
            return s ? [type, s.options[s.selectedIndex].textContent.trim()] : null;
        })()`);
        assert.ok(rows2, '这一步没有加进表单');
        assert.ok(rows2[1].endsWith('（已不存在）') && rows2[1].includes(rows2[0]), rows2[1]);
        assert.strictEqual(await page.eval(`collectPipelineFormData(document.createElement('form'))`), null);
        assert.deepStrictEqual(await page.eval('window.__toasts'), [await t(page, 'system.pipeline.msg.stepDefMissing', { n: 1 })]);
    });

    test('新加一行但没选步骤定义：保存时拦下并提示第几步，不再悄悄丢掉', async page => {
        await setup(page);
        await load(page, [{ stepTemplateId: 1, order: 1 }]);
        await page.eval(`(async () => { await addPipelineStepRef('ci'); return true; })()`);
        assert.strictEqual(await page.eval(`collectPipelineFormData(document.createElement('form'))`), null);
        assert.deepStrictEqual(await page.eval('window.__toasts'), [await t(page, 'system.pipeline.msg.stepDefRequired', { n: 2 })]);
    });

    test('新建流水线模版的默认步骤：只带启用的步骤定义，不带已停用的', async page => {
        await setup(page);
        const ids = await page.eval(`(async () => {
            window.loadPipelineStepDefs = () => Promise.resolve(pipelineStepDefCache);
            await initDefaultPipelineSteps();
            return Array.from(document.querySelectorAll('#pipelineCiStepsContainer select[name^="stepTemplateId_"], #pipelineCdStepsContainer select[name^="stepTemplateId_"]')).map(s => s.value);
        })()`);
        assert.deepStrictEqual(ids, ['1']);
    });

    test('对照：步骤都引用启用的定义时，照常收集', async page => {
        await setup(page);
        const rows = await load(page, [{ stepTemplateId: 1, order: 1 }]);
        assert.deepStrictEqual(rows.map(r => r.value), ['1']);
        const steps = await page.eval('collectPipelineSteps()');
        assert.deepStrictEqual(steps.map(s => [s.stepTemplateId, s.order]), [[1, 1]]);
        assert.deepStrictEqual(await page.eval('window.__toasts'), []);
        assert.deepStrictEqual(page.errors(), []);
    });
});
