'use strict';
/**
 * 代码扫描只能放 CI 阶段（走查 W5）：选了代码扫描类型，阶段下拉里的 CD 不能选，阶段自动是 CI；
 * 换回其他类型后 CD 恢复可选；编辑已有的代码扫描步骤时同样不能选 CD。
 * 原来 CD 仍可选，选了只在下拉下方出一行提示、保存时拦下（这层兜底仍保留，见 step-def-quality-steps.test.js）。
 * fixture：fixtures/delete-reject.html（真实的 i18n、core.js、utils.js、ui.js、step-def.js、template.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

async function stub(page, stepDef) {
    await page.eval(`(() => {
        window.notify = () => {};
        window.loadStepDefs = () => Promise.resolve();
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            const u = String(url);
            const json = body => Promise.resolve(new Response(JSON.stringify(body), { status: 200 }));
            if (method === 'GET' && /\\/api\\/pipeline-step-def\\/\\d+$/.test(u)) return json(${JSON.stringify(stepDef || {})});
            return json(method === 'GET' ? [] : {});
        };
        return true;
    })()`);
}

function phaseState(form) {
    return `(() => {
        const s = document.querySelector('${form} [name="phase"]');
        const opt = v => s.querySelector('option[value="' + v + '"]');
        return { value: s.value, ciDisabled: opt('ci').disabled, cdDisabled: opt('cd').disabled };
    })()`;
}

function setType(form, type) {
    return `(async () => {
        const s = document.querySelector('${form} [name="stepType"]');
        s.value = '${type}';
        await onStepDefTypeChange(s);
        return true;
    })()`;
}

function setPhase(form, value) {
    return `(() => {
        const s = document.querySelector('${form} [name="phase"]');
        s.value = '${value}';
        s.dispatchEvent(new Event('change', { bubbles: true }));
        return true;
    })()`;
}

const C = '#createStepDefForm';
const E = '#editStepDefForm';

suite('代码扫描：阶段只能选 CI', '/__test__/core/delete-reject.html', ({ test }) => {
    test('新建时选代码扫描：CD 不可选，阶段是 CI', async page => {
        await stub(page);
        await page.eval('(showCreateStepDefModal(), true)');
        await page.eval(setType(C, 'code_scan'));
        assert.deepStrictEqual(await page.eval(phaseState(C)), { value: 'ci', ciDisabled: false, cdDisabled: true });
        assert.deepStrictEqual(page.errors(), []);
    });

    test('「测试」放在 CD 后换成代码扫描：阶段自动回到 CI，CD 不可选；再换回「测试」CD 恢复可选', async page => {
        await stub(page);
        await page.eval('(showCreateStepDefModal(), true)');
        await page.eval(setType(C, 'test'));
        await page.eval(setPhase(C, 'cd'));
        assert.deepStrictEqual(await page.eval(phaseState(C)), { value: 'cd', ciDisabled: false, cdDisabled: false });
        await page.eval(setType(C, 'code_scan'));
        assert.deepStrictEqual(await page.eval(phaseState(C)), { value: 'ci', ciDisabled: false, cdDisabled: true });
        const warn = await page.eval(`(() => { const el = document.querySelector('${C} [data-phase-warning]'); return el && !el.hidden ? el.textContent.trim() : ''; })()`);
        assert.strictEqual(warn, '', '阶段已自动改成 CI，不应再显示只能放 CI 的提示');
        await page.eval(setType(C, 'test'));
        assert.strictEqual((await page.eval(phaseState(C))).cdDisabled, false);
    });

    test('编辑已有的代码扫描步骤：CD 不可选', async page => {
        await stub(page, { id: 21, name: '代码扫描', stepType: 'code_scan', phase: 'ci', timeoutSeconds: 900, status: 1,
            contentConfig: { componentId: '7', scanCommand: 'sonar-scanner' } });
        await page.eval('(async () => { await editStepDef(21); return true; })()');
        assert.deepStrictEqual(await page.eval(phaseState(E)), { value: 'ci', ciDisabled: false, cdDisabled: true });
    });

    test('编辑其他类型的步骤：CD 可选', async page => {
        await stub(page, { id: 22, name: '集成测试', stepType: 'test', phase: 'cd', timeoutSeconds: 600, status: 1, contentConfig: {} });
        await page.eval('(async () => { await editStepDef(22); return true; })()');
        assert.deepStrictEqual(await page.eval(phaseState(E)), { value: 'cd', ciDisabled: false, cdDisabled: false });
    });
});
