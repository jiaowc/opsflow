'use strict';
/**
 * 组件类型扩展点 registerComponentType({ value, label, urlHint?, urlPlaceholder? })：
 * - 扩展注册的类型插在「其他」之前，按注册顺序；value 已存在（内置或已注册）时忽略，没有 value 的忽略；
 * - 添加 / 编辑组件的类型下拉、组件列表的类型列都显示注册项；
 * - 访问地址的提示和占位用注册项自带的文案，没有就和其他非镜像仓库类型一样（无提示、通用占位）；
 * - label 等可以是 getter，随语言变化；
 * - 没有扩展注册时，下拉、提示、占位与原来完全一致（社区版）。
 * fixture：fixtures/edit-forms.html（真实的 i18n、core.js、utils.js、ui.js 和系统模块）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** GET 一律回空列表，notify 静默 */
async function stub(page) {
    await page.eval(`(() => {
        window.notify = () => {};
        window.fetch = () => Promise.resolve(new Response('[]', { status: 200 }));
        return true;
    })()`);
}

const wait = (page, ms = 150) => page.eval(`new Promise(r => setTimeout(() => r(true), ${ms}))`);

/** 打开添加组件弹窗，返回类型下拉的选项（去掉「请选择」） */
async function addModalOptions(page) {
    await page.eval(`(showAddComponentModal(), true)`);
    await wait(page);
    return page.eval(`[...document.querySelectorAll('#createComponentForm select[name="type"] option')]
        .filter(o => o.value).map(o => o.value + '=' + o.textContent.trim())`);
}

/** 在添加弹窗里选一个类型，返回地址下方提示和输入框占位 */
const pickType = (page, value) => page.eval(`(() => {
    const form = document.getElementById('createComponentForm');
    const s = form.querySelector('select[name="type"]');
    s.value = ${JSON.stringify(value)};
    s.dispatchEvent(new Event('change'));
    return { hint: form.querySelector('.component-url-hint').textContent, placeholder: form.querySelector('input[name="url"]').placeholder };
})()`);

const BUILTIN = ['gitlab=GitLab', 'github=GitHub', 'git=通用 Git（Gitee、GitCode、Gitea 等）', 'harbor=Harbor', 'registry_v2=Docker Registry V2', 'nexus=Nexus',
    'sonarqube=SonarQube', 'k8s=K8s', 'other=其他'];

const REGISTER = `(() => {
    registerComponentType({ value: 'nacos', label: 'Nacos 配置中心',
        urlHint: '填写 Nacos 控制台地址', urlPlaceholder: '例如：http://nacos.example.com:8848' });
    registerComponentType({ value: 'apollo', get label() { return window.__lang === 'en' ? 'Apollo config' : 'Apollo 配置中心'; } });
    registerComponentType({ value: 'nacos', label: '重复的 Nacos' });
    registerComponentType({ value: 'gitlab', label: '假 GitLab' });
    registerComponentType({ label: '没有 value' });
    registerComponentType(null);
    return true;
})()`;

suite('组件类型扩展点 registerComponentType', '/__test__/core/edit-forms.html', ({ test }) => {
    test('没有扩展注册时：类型下拉、地址提示和占位与原来一致', async page => {
        await stub(page);
        const builtinLabels = await page.eval(`(() => { const s = document.createElement('select'); s.innerHTML = componentTypeOptionsHtml(''); return [...s.options].map(o => o.value + '=' + o.textContent.trim()); })()`);
        assert.strictEqual(builtinLabels.length, BUILTIN.length, JSON.stringify(builtinLabels));
        const options = await addModalOptions(page);
        assert.deepStrictEqual(options.map(o => o.split('=')[0]), BUILTIN.map(o => o.split('=')[0]));
        assert.strictEqual(options[options.length - 1], 'other=其他');
        const general = await page.eval(`t('system.component.urlPlaceholder')`);
        assert.deepStrictEqual(await pickType(page, 'gitlab'), { hint: '', placeholder: general });
        const harbor = await pickType(page, 'harbor');
        assert.strictEqual(harbor.hint, await page.eval(`t('system.component.urlHintHarbor')`));
        assert.strictEqual(harbor.placeholder, await page.eval(`t('system.component.urlPlaceholderHarbor')`));
        // 通用 Git：提示填 Git 服务地址、仓库路径在服务里填
        const git = await pickType(page, 'git');
        assert.ok(git.hint.includes('仓库路径'), git.hint);
        assert.ok(git.placeholder.includes('gitee.com'), git.placeholder);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('注册项插在「其他」之前、按注册顺序；重复 value 和没有 value 的忽略', async page => {
        await stub(page);
        assert.strictEqual(await page.eval(`typeof window.registerComponentType`), 'function');
        await page.eval(REGISTER);
        const options = await addModalOptions(page);
        assert.deepStrictEqual(options.map(o => o.split('=')[0]),
            ['gitlab', 'github', 'git', 'harbor', 'registry_v2', 'nexus', 'sonarqube', 'k8s', 'nacos', 'apollo', 'other']);
        assert.ok(options.includes('nacos=Nacos 配置中心'), JSON.stringify(options));
        assert.ok(options.includes('apollo=Apollo 配置中心'), JSON.stringify(options));
        assert.ok(options.includes('gitlab=GitLab'), '内置项不被覆盖：' + JSON.stringify(options));
        assert.ok(!options.some(o => o.includes('重复') || o.includes('没有 value')), JSON.stringify(options));
        assert.deepStrictEqual(page.errors(), []);
    });

    test('地址提示和占位：注册项用自带文案，没带的用通用占位、无提示；内置镜像仓库类型不变', async page => {
        await stub(page);
        await page.eval(REGISTER);
        await addModalOptions(page);
        assert.deepStrictEqual(await pickType(page, 'nacos'), { hint: '填写 Nacos 控制台地址', placeholder: '例如：http://nacos.example.com:8848' });
        const general = await page.eval(`t('system.component.urlPlaceholder')`);
        assert.deepStrictEqual(await pickType(page, 'apollo'), { hint: '', placeholder: general });
        const harbor = await pickType(page, 'harbor');
        assert.strictEqual(harbor.hint, await page.eval(`t('system.component.urlHintHarbor')`));
        assert.strictEqual(harbor.placeholder, await page.eval(`t('system.component.urlPlaceholderHarbor')`));
        // 注册项不是镜像仓库类型
        assert.strictEqual(await page.eval(`isRegistryComponentType('nacos')`), false);
        assert.deepStrictEqual(page.errors(), []);
    });

    test('编辑弹窗选中注册类型、不标「未知」；组件列表显示注册项的名称，label 的 getter 随语言变化', async page => {
        await stub(page);
        await page.eval(REGISTER);
        await page.eval(`(showEditComponentModal({ id: 5, name: 'nacos-prod', type: 'nacos', url: 'http://nacos:8848', authType: 'none', status: 1 }), true)`);
        await wait(page);
        const edit = await page.eval(`(() => {
            const s = document.getElementById('editComponentTypeSelect');
            const form = s.closest('form');
            return { value: s.value, text: s.options[s.selectedIndex].textContent.trim(), kept: s.querySelectorAll('[data-kept-state]').length,
                hint: form.querySelector('.component-url-hint').textContent };
        })()`);
        assert.deepStrictEqual(edit, { value: 'nacos', text: 'Nacos 配置中心', kept: 0, hint: '填写 Nacos 控制台地址' });
        const rows = await page.eval(`(() => {
            document.body.insertAdjacentHTML('beforeend', '<table><tbody id="componentList"></tbody></table>');
            const list = [{ id: 5, name: 'nacos-prod', type: 'nacos', url: 'http://nacos:8848', authType: 'none', status: 1 },
                { id: 6, name: 'apollo-prod', type: 'apollo', url: 'http://apollo:8070', authType: 'none', status: 1 }];
            renderComponentList(list);
            const zh = [...document.querySelectorAll('#componentList tr')].map(tr => tr.textContent);
            window.__lang = 'en';
            renderComponentList(list);
            const en = [...document.querySelectorAll('#componentList tr')].map(tr => tr.textContent);
            return { zh, en };
        })()`);
        assert.ok(rows.zh[0].includes('Nacos 配置中心'), rows.zh[0]);
        assert.ok(rows.zh[1].includes('Apollo 配置中心'), rows.zh[1]);
        assert.ok(rows.en[1].includes('Apollo config'), rows.en[1]);
        assert.deepStrictEqual(page.errors(), []);
    });
});
