'use strict';
/**
 * 切换语言时，当前页面里用户改过还没保存的表单不被重新加载覆盖（UF-14）。
 * fixture：fixtures/locale-switch.html（真实的 i18n、core.js、utils.js、ui.js，激活页面里有 LDAP 表单、安全设置单选）。
 * reloadActiveSection 换成计数器：调到它就说明页面会按服务端的值重绘（表单被覆盖）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

async function setUp(page) {
    await page.eval(`(() => {
        window.__reloads = 0;
        window.__notices = [];
        window.reloadActiveSection = () => { window.__reloads++; };
        window.notify = (message, type) => { window.__notices.push({ message, type }); };
        return true;
    })()`);
}

async function switchLocale(page, locale) {
    await page.eval(`(setLocale(${JSON.stringify(locale)}), true)`);
    return page.eval(`({ reloads: window.__reloads, notices: window.__notices })`);
}

suite('切换语言：保留页面里未保存的表单', '/__test__/core/locale-switch.html', ({ test }) => {
    test('LDAP 地址改过后切换语言：不重新加载，输入保留，提示一次', async page => {
        await setUp(page);
        await page.click('#ldapConfigForm [name=url]');
        await page.eval(`(document.querySelector('#ldapConfigForm [name=url]').select(), true)`);
        await page.type('ldap://typed');
        const r = await switchLocale(page, 'en');
        assert.strictEqual(r.reloads, 0);
        assert.strictEqual(await page.eval(`document.querySelector('#ldapConfigForm [name=url]').value`), 'ldap://typed');
        assert.strictEqual(r.notices.length, 1);
        assert.match(r.notices[0].message, /unsaved/i);
    });

    test('安全设置单选改过后切换语言：不重新加载', async page => {
        await setUp(page);
        await page.click('#securityTwoFactorForm [value=required]');
        const r = await switchLocale(page, 'en');
        assert.strictEqual(r.reloads, 0);
        assert.strictEqual(await page.eval(`document.querySelector('#securityTwoFactorForm [value=required]').checked`), true);
    });

    test('标了 data-dirty-scope 的区域（品牌设置）改过后同样保留', async page => {
        await setUp(page);
        await page.click('#brandingTitleInput');
        await page.type('X');
        const r = await switchLocale(page, 'en');
        assert.strictEqual(r.reloads, 0);
    });

    test('对照：没改过时照常重新加载，不提示', async page => {
        await setUp(page);
        const r = await switchLocale(page, 'en');
        assert.strictEqual(r.reloads, 1);
        assert.strictEqual(r.notices.length, 0);
    });

    test('代码回填（不是用户输入）不算改动', async page => {
        await setUp(page);
        await page.eval(`(() => {
            const el = document.querySelector('#ldapConfigForm [name=url]');
            el.value = 'ldap://from-server';
            el.dispatchEvent(new Event('input', { bubbles: true }));
            return true;
        })()`);
        assert.strictEqual((await switchLocale(page, 'en')).reloads, 1);
    });

    test('列表搜索框（不在表单里）输入后切换语言照常重新加载', async page => {
        await setUp(page);
        await page.click('#listSearch');
        await page.type('abc');
        assert.strictEqual((await switchLocale(page, 'en')).reloads, 1);
    });

    test('改了又改回原值不算改动', async page => {
        await setUp(page);
        await page.click('#ldapConfigForm [name=baseDn]');
        await page.type('a');
        await page.press('Backspace');
        assert.strictEqual((await switchLocale(page, 'en')).reloads, 1);
    });

    test('进入页面（showSection）后旧的改动标记清掉', async page => {
        await setUp(page);
        await page.click('#ldapConfigForm [name=baseDn]');
        await page.type('a');
        await page.eval(`(resetSectionDirtyState(document.getElementById('auth-config-section')), true)`);
        assert.strictEqual((await switchLocale(page, 'en')).reloads, 1);
    });

    test('弹窗表单改过后切换语言：不按新语言重绘弹窗，输入保留', async page => {
        await setUp(page);
        await page.eval(`(window.__modalRedraws = 0, showModal('t', '<form><input id="mf"></form>', null, { onLocaleChange: () => { window.__modalRedraws++; } }), true)`);
        await page.click('#mf');
        await page.type('hello');
        await switchLocale(page, 'en');
        assert.strictEqual(await page.eval(`window.__modalRedraws`), 0);
        assert.strictEqual(await page.eval(`document.getElementById('mf').value`), 'hello');
        await page.eval(`(closeModal(), true)`);
    });
});
