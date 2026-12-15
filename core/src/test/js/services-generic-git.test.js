'use strict';
/**
 * 服务表单的 Git 组件下拉：除 GitLab、GitHub 外也列出通用 Git 组件（Gitee、GitCode、Gitea 等），
 * 其他类型（如 Harbor）和停用的组件不列；组件后的类型名用短名称「通用 Git」。
 * fixture：fixtures/edit-forms.html（真实的 i18n、core.js、utils.js、ui.js 和服务模块）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

const COMPONENTS = [
    { id: 1, name: 'corp-gitlab', type: 'gitlab', url: 'https://git.example.com', status: 1 },
    { id: 2, name: 'gitcode', type: 'git', url: 'https://gitcode.com', status: 1 },
    { id: 3, name: 'harbor', type: 'harbor', url: 'https://harbor.example.com', status: 1 },
    { id: 4, name: 'old-gitee', type: 'git', url: 'https://gitee.com', status: 0 }
];

suite('服务表单关联通用 Git 组件', '/__test__/core/edit-forms.html', ({ test }) => {
    test('下拉列出 GitLab 和启用的通用 Git 组件，类型名为短名称', async page => {
        await page.eval(`(() => {
            window.notify = () => {};
            window.fetch = () => Promise.resolve(new Response(${JSON.stringify(JSON.stringify(COMPONENTS))}, { status: 200 }));
            return true;
        })()`);
        await page.eval(`loadServiceGitComponents().then(() => true)`);
        const options = await page.eval(`(() => {
            const s = document.createElement('select');
            s.innerHTML = renderServiceComponentOptions('');
            return [...s.options].filter(o => o.value).map(o => o.value + '=' + o.textContent.trim());
        })()`);
        assert.deepStrictEqual(options, ['1=corp-gitlab (GitLab)', '2=gitcode (通用 Git)']);
        const hint = await page.eval(`t('services.form.componentHint')`);
        assert.ok(hint.includes('通用 Git'), hint);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('已关联但停用的通用 Git 组件保留并标为停用', async page => {
        await page.eval(`(() => {
            window.notify = () => {};
            window.fetch = () => Promise.resolve(new Response(${JSON.stringify(JSON.stringify(COMPONENTS))}, { status: 200 }));
            return true;
        })()`);
        await page.eval(`loadServiceGitComponents().then(() => true)`);
        const kept = await page.eval(`(() => {
            const s = document.createElement('select');
            s.innerHTML = renderServiceComponentOptions(4);
            const o = s.querySelector('option[value="4"]');
            return o ? o.textContent.trim() : null;
        })()`);
        assert.ok(kept && kept.includes('old-gitee (通用 Git)'), kept);
        assert.deepStrictEqual(page.errors(), []);
    });
});
