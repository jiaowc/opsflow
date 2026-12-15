'use strict';
/**
 * 模版保存前的结构检查（YAML 格式、kind 等）是硬错误：有错误时一律拦下，再点一次「确认」也不能保存；
 * 检查面板里显示行号和原因。原来的 ${变量} 写法提示仍是软提示，再点一次「确认」照常保存。
 * fixture：fixtures/delete-reject.html（含真实的 template.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const HARD = {
    passed: false, blocked: true, issues: [], used: [], passthrough: [], supported: [],
    errors: [{ line: 2, message: 'kind 是 StatefulSet，Deployment 模版应为 Deployment' }]
};
const SOFT = {
    passed: false, issues: [{ placeholder: '${serviceNmae}', lines: [4], message: '不是平台支持的变量', suggestion: 'serviceName' }],
    used: [], passthrough: [], supported: []
};

/** 建一个只含 Deployment 内容框的表单，检查接口固定返回 body */
async function setup(page, body) {
    await page.eval(`(() => {
        window.__checks = 0;
        window.fetch = (url) => {
            if (String(url).includes('/check-variables')) {
                window.__checks++;
                return Promise.resolve(new Response(${JSON.stringify(JSON.stringify(body))}, { status: 200 }));
            }
            return Promise.resolve(new Response('[]', { status: 200 }));
        };
        document.body.insertAdjacentHTML('beforeend',
            '<form id="tplForm"><textarea name="content">apiVersion: apps/v1\\nkind: StatefulSet</textarea>'
            + buildTemplateVarCheckHtml({ type: 'deployment', textareaName: 'content' }) + '</form>');
        wireTemplateVarChecks(document.getElementById('tplForm'));
        return true;
    })()`);
}

/** 连点两次「确认」，中间隔开超过防双击的间隔（TEMPLATE_VAR_ACK_DELAY_MS = 800）；返回两次的结果 */
async function confirmTwice(page) {
    return page.eval(`(async () => {
        const form = document.getElementById('tplForm');
        const first = await passTemplateVarChecks(form);
        await new Promise(r => setTimeout(r, 950));
        const second = await passTemplateVarChecks(form);
        return [first, second];
    })()`);
}

const panelText = page => page.eval(`document.querySelector('#tplForm [data-role="tplVarCheckResult"]').textContent`);
const panelClass = page => page.eval(`document.querySelector('#tplForm [data-role="tplVarCheckResult"]').className`);

suite('模版结构检查是硬错误', '/__test__/core/delete-reject.html', ({ test }) => {
    test('有结构错误：两次「确认」都被拦下，每次都重新检查', async page => {
        await setup(page, HARD);
        assert.deepStrictEqual(await confirmTwice(page), [false, false]);
        assert.strictEqual(await page.eval('window.__checks'), 2);
    });

    test('有结构错误：面板显示行号和原因，按错误样式，不出现「再点一次确认会保存」', async page => {
        await setup(page, HARD);
        await confirmTwice(page);
        const text = await panelText(page);
        assert.ok(text.includes('kind 是 StatefulSet'), text);
        const lineText = await page.eval(`t('template.var.lines', { lines: 2 })`);
        assert.ok(text.includes(lineText), text);
        const softNote = await page.eval(`t('template.var.blockedNote')`);
        assert.ok(!text.includes(softNote), text);
        assert.ok((await panelClass(page)).includes('is-error'), await panelClass(page));
    });

    test('对照：只有变量写法提示时，再点一次「确认」照常保存', async page => {
        await setup(page, SOFT);
        assert.deepStrictEqual(await confirmTwice(page), [false, true]);
    });

    test('兼容：旧接口没有 errors 字段时按原来的软提示处理', async page => {
        await setup(page, { passed: true, issues: [], used: [], passthrough: [], supported: [] });
        assert.deepStrictEqual(await confirmTwice(page), [true, true]);
    });
});
