'use strict';
/**
 * 步骤管理里各类命令字段保存前检查 ${变量}：和模版内容框同一套检查面板，
 * 有问题时第一次「确定」不保存、展示问题，再点一次按原样保存（软提示）。
 * 变量清单和判断都在后端（check-variables 接口按 type 区分），前端只按字段挂检查单元。
 * fixture：fixtures/delete-reject.html（真实的 i18n、core.js、utils.js、ui.js、step-def.js、template.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const ISSUE = {
    passed: false,
    type: 'build-command',
    issues: [{ placeholder: '${evn}', lines: [1], message: '不是平台变量，平台不会替换，执行时交给 shell', suggestion: 'env' }],
    used: [],
    passthrough: ['$HOME'],
    supported: [{ name: 'env', description: '环境名称' }]
};

/** GET 返回空列表；check-variables 记下请求的 type 并按 checkResult 应答；其他写请求记下来 */
async function stub(page, checkResult) {
    await page.eval(`(() => {
        window.__writes = [];
        window.__checks = [];
        window.__toasts = [];
        window.notify = (message, type) => { window.__toasts.push({ message: String(message), type: type || null }); };
        window.loadStepDefs = () => Promise.resolve();
        window.fetch = (url, opts) => {
            const method = (opts && opts.method) || 'GET';
            const u = String(url);
            if (u.includes('/check-variables')) {
                window.__checks.push(JSON.parse(opts.body));
                return Promise.resolve(new Response(${JSON.stringify(JSON.stringify(checkResult))}, { status: 200 }));
            }
            if (method === 'GET') return Promise.resolve(new Response('[]', { status: 200 }));
            window.__writes.push(method + ' ' + u);
            return Promise.resolve(new Response('{}', { status: 200 }));
        };
        return true;
    })()`);
}

/** 打开新建步骤弹窗并选好步骤类型 */
async function openCreate(page, stepType) {
    await page.eval(`(async () => {
        showCreateStepDefModal();
        const form = document.getElementById('createStepDefForm');
        form.querySelector('[name="name"]').value = '测试步骤';
        const select = form.querySelector('[name="stepType"]');
        select.value = ${JSON.stringify(stepType)};
        await onStepDefTypeChange(select);
        return true;
    })()`);
}

/** 检查单元：类型 → 对应输入控件的 name */
const units = page => page.eval(`Array.from(document.querySelectorAll('#createStepDefForm .tpl-var-check-unit'))
    .map(u => u.getAttribute('data-tpl-type') + '=' + u.getAttribute('data-textarea-name'))`);

suite('步骤命令字段的变量检查', '/__test__/core/delete-reject.html', ({ test }) => {
    const CASES = [
        { stepType: 'build', expect: ['build-command=content_buildCommand'] },
        { stepType: 'docker_build', expect: ['dockerfile=content_dockerfileContent', 'docker-build-command=content_dockerBuildCommand'] },
        { stepType: 'push_image', expect: ['docker-push-command=content_dockerPushCommand'] },
        { stepType: 'deploy', expect: ['deploy-script=content_deployScript'] },
        { stepType: 'clean', expect: ['clean-command=content_cleanCommand'] }
    ];
    for (const c of CASES) {
        test(`${c.stepType}：命令字段下方有变量检查`, async page => {
            await stub(page, ISSUE);
            await openCreate(page, c.stepType);
            assert.deepStrictEqual(await units(page), c.expect);
        });
    }

    test('构建命令有问题：第一次确定不保存并显示问题，再点一次按原样保存', async page => {
        await stub(page, ISSUE);
        await openCreate(page, 'build');
        await page.eval(`(() => {
            document.querySelector('#createStepDefForm [name="content_buildCommand"]').value = 'npm run build:\${evn} && echo $HOME';
            return true;
        })()`);

        await page.eval('(async () => { await confirmModal(); return true; })()');
        assert.deepStrictEqual(await page.eval('window.__writes'), [], '第一次确定不应保存');
        assert.deepStrictEqual(await page.eval('window.__checks.map(c => c.type)'), ['build-command']);
        const panel = await page.eval(`document.querySelector('#createStepDefForm [data-role="tplVarCheckResult"]').textContent`);
        assert.ok(panel.includes('${evn}'), panel);
        assert.ok(panel.includes('$HOME'), '原样保留里应列出 shell 变量：' + panel);

        await page.eval('(async () => { await new Promise(r => setTimeout(r, 900)); await confirmModal(); return true; })()');
        assert.deepStrictEqual(await page.eval('window.__writes'), ['POST /api/pipeline-step-def/create']);
    });

    test('docker build 命令（单行输入框）检查通过时直接保存', async page => {
        await stub(page, { passed: true, used: [], issues: [], passthrough: [], supported: [] });
        await openCreate(page, 'docker_build');
        await page.eval(`(() => {
            const form = document.getElementById('createStepDefForm');
            const select = form.querySelector('[name="content_dockerfileTemplateId"]');
            select.add(new Option('Dockerfile', '1'));
            select.value = '1';
            form.querySelector('[name="content_dockerfileContent"]').value = 'FROM nginx';
            return true;
        })()`);
        await page.eval('(async () => { await confirmModal(); return true; })()');
        assert.deepStrictEqual((await page.eval('window.__checks.map(c => c.type)')).sort(), ['docker-build-command', 'dockerfile']);
        assert.deepStrictEqual(await page.eval('window.__writes'), ['POST /api/pipeline-step-def/create']);
    });

    test('流水线里覆盖构建命令也挂变量检查', async page => {
        await stub(page, ISSUE);
        const html = await page.eval(`(async () => buildPipelineStepOverrideHtml('s1', 'build', {}, null, {}, 60))()`);
        assert.ok(html.includes('data-tpl-type="build-command"'), html);
        assert.ok(html.includes('data-textarea-name="override_buildCommand_s1"'), html);
    });
});
