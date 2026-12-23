'use strict';
/**
 * 内联事件里的字符串参数：id 带引号等特殊字符时也要原样传给处理函数，不能跳出 JS 字符串（UF-45）；
 * 改写法后普通 id 照常传入（UF-45、N-3～N-6）。
 * HTML 转义只保护属性这一层，浏览器还原实体后整段属性值按 JS 执行，所以参数要用 escapeHtml(JSON.stringify(x))。
 * 步骤行的 stepId 由 'step_' + 计数器生成，真实路径构造不出特殊字符，只测普通值；写法由 check-html-escape.js 兜住。
 * fixture：fixtures/pipeline-step-editor.html（真实的 i18n、core.js、utils.js、ui.js、modules/step-def.js、modules/system.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

// 能跳出单引号字符串的 id：旧写法下 window.__xss 会被置 1
const EVIL = "x'); window.__xss = 1; ('";

/** 把 window 上的处理函数换成只记录参数的桩 */
function spyOn(page, names) {
    return page.eval(`(() => {
        window.__calls = [];
        ${JSON.stringify(names)}.forEach(name => {
            window[name] = (...args) => { window.__calls.push([name].concat(args.filter(a => typeof a === 'string' || typeof a === 'number'))); };
        });
        return true;
    })()`);
}

/** 渲染带「模板下拉」的差异覆盖面板（stepType 从 PIPELINE_STEP_OVERRIDE_KEYS 里找，不写死），触发下拉的 change */
async function changeOverrideTemplate(page, stepId) {
    return page.eval(`(async () => {
        const stepId = ${JSON.stringify(stepId)};
        let html = '';
        for (const type of Object.keys(PIPELINE_STEP_OVERRIDE_KEYS)) {
            html = await buildPipelineStepOverrideHtml(stepId, type, {}, null, {}, null);
            if (html.includes('data-template-type=')) break;
            html = '';
        }
        if (!html) return 'no-template-select';
        document.getElementById('overrideHost').innerHTML = html;
        const select = document.querySelector('#overrideHost select[data-template-type]');
        select.dispatchEvent(new Event('change'));
        return true;
    })()`);
}

/** 加一行 CI 步骤，执行「上移」「下移」「删除」按钮和步骤定义下拉的内联处理函数（只有一行时上下移按钮是禁用的，直接调 onclick） */
async function operateStepRow(page, counter) {
    return page.eval(`(async () => {
        pipelineStepCounter = ${JSON.stringify(counter)};
        await addPipelineStepRef('ci');
        const row = document.querySelector('#pipelineCiStepsContainer .pipeline-step-item');
        if (!row) return 'no-row';
        row.querySelector('[data-step-move="up"]').onclick();
        row.querySelector('[data-step-move="down"]').onclick();
        row.querySelector('.btn-danger').onclick();
        row.querySelector('select[name^="stepTemplateId_"]').onchange();
        return row.getAttribute('data-step-id');
    })()`);
}

const xss = page => page.eval('window.__xss === undefined ? null : window.__xss');
const calls = page => page.eval('window.__calls');

suite('内联事件的字符串参数', '/__test__/core/pipeline-step-editor.html', ({ test }) => {
    test('差异覆盖的模板下拉（UF-45）：特殊字符的 stepId 原样传入，不执行', async page => {
        await spyOn(page, ['onPipelineOverrideTemplateChange']);
        assert.strictEqual(await changeOverrideTemplate(page, EVIL), true);
        assert.strictEqual(await xss(page), null);
        assert.deepStrictEqual(await calls(page), [['onPipelineOverrideTemplateChange', EVIL]]);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('差异覆盖的模板下拉：普通 stepId 照常传入', async page => {
        await spyOn(page, ['onPipelineOverrideTemplateChange']);
        assert.strictEqual(await changeOverrideTemplate(page, 'step_3'), true);
        assert.deepStrictEqual(await calls(page), [['onPipelineOverrideTemplateChange', 'step_3']]);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('步骤行的上移、下移、删除、换步骤定义（N-3～N-6）：stepId 照常传入', async page => {
        await spyOn(page, ['movePipelineStep', 'removePipelineStep', 'onPipelineStepDefChange']);
        const stepId = await operateStepRow(page, 7);
        assert.strictEqual(stepId, 'step_7');
        assert.deepStrictEqual(await calls(page), [
            ['movePipelineStep', 'step_7', -1],
            ['movePipelineStep', 'step_7', 1],
            ['removePipelineStep', 'step_7'],
            ['onPipelineStepDefChange', 'step_7']
        ]);
        assert.deepStrictEqual(page.errors(), []);
    });
});
