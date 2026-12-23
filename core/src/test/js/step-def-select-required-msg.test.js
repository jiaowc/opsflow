'use strict';
/**
 * 步骤定义必填提示的用词：下拉类字段（组件、普通下拉、模版）没选时提示「请选择 …」，文本字段留空仍是「请填写 …」。
 * 走查 W6：代码扫描不选 SonarQube 组件时原来提示「请填写 SonarQube 组件」，组件是下拉框。
 * fixture：fixtures/delete-reject.html（真实的 i18n、core.js、utils.js、ui.js、step-def.js、template.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const F = '#createStepDefForm';

async function stub(page) {
    await page.eval(`(() => {
        window.__notes = [];
        window.notify = msg => { window.__notes.push(String(msg)); };
        window.loadStepDefs = () => Promise.resolve();
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            const json = body => Promise.resolve(new Response(JSON.stringify(body), { status: 200 }));
            if (method === 'GET' && String(url).indexOf('/api/component/options') === 0) {
                return json([{ id: 7, name: '公司 Sonar', type: 'sonarqube', url: 'http://sonar.local', status: 1 }]);
            }
            return json(method === 'GET' ? [] : {});
        };
        return true;
    })()`);
}

function openCodeScan() {
    return `(async () => {
        showCreateStepDefModal();
        const form = document.querySelector('${F}');
        form.querySelector('[name="name"]').value = '代码扫描';
        const select = form.querySelector('[name="stepType"]');
        select.value = 'code_scan';
        await onStepDefTypeChange(select);
        return true;
    })()`;
}

function collectWith(componentId, scanCommand) {
    return `(() => {
        window.__notes = [];
        const form = document.querySelector('${F}');
        form.querySelector('[name="content_componentId"]').value = ${JSON.stringify(componentId)};
        form.querySelector('[name="content_scanCommand"]').value = ${JSON.stringify(scanCommand)};
        const data = collectStepDefFormData(form);
        return { data, notes: window.__notes.slice() };
    })()`;
}

suite('步骤定义：下拉字段未选时提示「请选择」', '/__test__/core/delete-reject.html', ({ test }) => {
    test('代码扫描不选 SonarQube 组件：提示「请选择 SonarQube 组件」', async page => {
        await stub(page);
        await page.eval(openCodeScan());
        const r = await page.eval(collectWith('', 'sonar-scanner'));
        assert.strictEqual(r.data, null);
        assert.deepStrictEqual(r.notes, ['请选择 SonarQube 组件']);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('文本字段留空仍提示「请填写」', async page => {
        await stub(page);
        await page.eval(openCodeScan());
        const r = await page.eval(collectWith('7', ''));
        assert.strictEqual(r.data, null);
        assert.deepStrictEqual(r.notes, ['请填写 扫描命令']);
    });

    test('英文界面：下拉字段提示 Please select，文本字段提示 Please fill in', async page => {
        await stub(page);
        await page.eval(`(setLocale('en'), true)`);
        await page.eval(openCodeScan());
        const select = await page.eval(collectWith('', 'sonar-scanner'));
        assert.deepStrictEqual(select.notes, ['Please select SonarQube component']);
        const text = await page.eval(collectWith('7', ''));
        assert.deepStrictEqual(text.notes, ['Please fill in Scan command']);
    });
});
