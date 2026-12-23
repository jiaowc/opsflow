'use strict';
/**
 * 左上角品牌区（方案 A）：品牌区并入侧栏 + 流水线图标 + 大小写字标。
 * - 控制台品牌区有图标 [data-brand-mark]（内联 SVG）和字标「OpsFlow」，「Flow」单独用品牌色；
 * - 品牌区宽度和侧栏一样，底色是侧栏顶部色，右边框是侧栏边框色，看起来侧栏从顶到底一整条；
 * - 字标不翻译，切换语言（applyI18n）后不被重置成别的文字；
 * - 登录页左栏同样是图标 + 字标；
 * - 标签页标题后缀统一取 OpsFlowBrand.TITLE_SUFFIX（' - OpsFlow'）。
 * fixture：fixtures/brand.html（真实的 i18n.js、brand.js、core.js 和 style.css，顶栏/侧栏/登录页左栏照搬线上页面）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 读品牌区的状态：图标、字标文字、Flow 颜色、宽度和底色 */
function brandState(page, selector) {
    return page.eval(`(() => {
        const css = getComputedStyle(document.documentElement);
        const probe = document.createElement('span');
        document.body.appendChild(probe);
        const color = v => { probe.style.color = css.getPropertyValue(v).trim(); return getComputedStyle(probe).color; };
        const primary = color('--primary');
        const sidebarTop = color('--sidebar-top');
        const sidebarBorder = color('--bg-sidebar-border');
        probe.remove();
        const brand = document.querySelector(${JSON.stringify(selector)});
        const mark = brand.querySelector('[data-brand-mark]');
        const word = brand.querySelector('[data-brand-text]');
        const accent = word && word.querySelector('.brand-wordmark-accent');
        const markRect = mark ? mark.getBoundingClientRect() : null;
        return {
            hasSvg: !!(mark && mark.querySelector('svg')),
            markVisible: !!(markRect && markRect.width > 0 && markRect.height > 0),
            markHidden: !!(mark && mark.hidden),
            text: word ? word.textContent : null,
            accent: accent ? accent.textContent : null,
            accentIsPrimary: !!accent && getComputedStyle(accent).color === primary,
            wordIsPrimary: !!word && getComputedStyle(word).color === primary,
            hasI18n: !!(word && word.hasAttribute('data-i18n')),
            fontSize: word ? getComputedStyle(word).fontSize : null,
            singleLine: word ? getComputedStyle(word).whiteSpace === 'nowrap' && getComputedStyle(word).textOverflow === 'ellipsis' : false,
            bg: getComputedStyle(brand).backgroundColor,
            borderRight: getComputedStyle(brand).borderRightColor,
            sidebarTop, sidebarBorder
        };
    })()`);
}

suite('品牌区（方案 A）', '/__test__/core/brand.html', ({ test }) => {
    test('控制台：品牌区有流水线图标 SVG，字标是 OpsFlow 且 Flow 单独用品牌色，不带 data-i18n', async page => {
        await page.eval(`(__mountDashboard(), true)`);
        const s = await brandState(page, '.brand-header-dashboard');
        assert.deepStrictEqual(
            { hasSvg: s.hasSvg, markVisible: s.markVisible, text: s.text, accent: s.accent, accentIsPrimary: s.accentIsPrimary, wordIsPrimary: s.wordIsPrimary, hasI18n: s.hasI18n, fontSize: s.fontSize, singleLine: s.singleLine },
            { hasSvg: true, markVisible: true, text: 'OpsFlow', accent: 'Flow', accentIsPrimary: true, wordIsPrimary: false, hasI18n: false, fontSize: '17px', singleLine: true });
        assert.deepStrictEqual(page.errors(), []);
    });

    test('控制台：品牌区宽度等于侧栏宽度（同一个 clamp 变量），左边对齐；底色是侧栏顶部色、右边框是侧栏边框色', async page => {
        await page.eval(`(__mountDashboard(), true)`);
        const r = await page.eval(`(() => {
            const brand = document.querySelector('.brand-header-dashboard').getBoundingClientRect();
            const sidebar = document.querySelector('.sidebar').getBoundingClientRect();
            return { brand: brand.width, sidebar: sidebar.width, left: brand.left, sidebarLeft: sidebar.left };
        })()`);
        assert.ok(r.sidebar >= 208 && r.sidebar <= 240, JSON.stringify(r));
        assert.deepStrictEqual({ width: r.brand, left: r.left }, { width: r.sidebar, left: r.sidebarLeft });
        const s = await brandState(page, '.brand-header-dashboard');
        assert.strictEqual(s.bg, s.sidebarTop);
        assert.strictEqual(s.borderRight, s.sidebarBorder);
    });

    test('控制台：品牌区底边和顶栏底边对齐，顶栏白条只留在右侧', async page => {
        await page.eval(`(__mountDashboard(), true)`);
        const r = await page.eval(`(() => {
            const header = document.querySelector('.dashboard-header').getBoundingClientRect();
            const brand = document.querySelector('.brand-header-dashboard').getBoundingClientRect();
            return { headerTop: header.top, headerBottom: header.bottom, headerLeft: header.left, brandTop: brand.top, brandBottom: brand.bottom, brandLeft: brand.left };
        })()`);
        assert.deepStrictEqual(
            { top: r.brandTop, bottom: r.brandBottom, left: r.brandLeft },
            { top: r.headerTop, bottom: r.headerBottom, left: r.headerLeft });
    });

    test('切换到英文再切回中文：字标仍是 OpsFlow，Flow 仍单独着色', async page => {
        await page.eval(`(__mountDashboard(), true)`);
        await page.eval(`(setLocale('en'), applyI18n(document), true)`);
        const en = await brandState(page, '.brand-header-dashboard');
        await page.eval(`(setLocale('zh'), applyI18n(document), true)`);
        const zh = await brandState(page, '.brand-header-dashboard');
        for (const s of [en, zh]) {
            assert.deepStrictEqual({ text: s.text, accent: s.accent, accentIsPrimary: s.accentIsPrimary }, { text: 'OpsFlow', accent: 'Flow', accentIsPrimary: true });
        }
    });

    test('登录页：左栏同样是流水线图标 + OpsFlow 字标（Flow 单独着色），不带 data-i18n', async page => {
        await page.eval(`(__mountLogin(), true)`);
        const s = await brandState(page, '.login-brand-head');
        assert.deepStrictEqual(
            { hasSvg: s.hasSvg, markVisible: s.markVisible, text: s.text, accent: s.accent, accentIsPrimary: s.accentIsPrimary, hasI18n: s.hasI18n },
            { hasSvg: true, markVisible: true, text: 'OpsFlow', accent: 'Flow', accentIsPrimary: true, hasI18n: false });
        await page.eval(`(setLocale('en'), applyI18n(document), true)`);
        const en = await brandState(page, '.login-brand-head');
        assert.deepStrictEqual({ text: en.text, accent: en.accent }, { text: 'OpsFlow', accent: 'Flow' });
    });

    test('OpsFlowBrand：标题为空或忽略大小写等于 opsflow 算默认；renderWordmark 输出双色字标', async page => {
        const r = await page.eval(`(() => {
            const el = document.createElement('h1');
            el.textContent = '旧文字';
            OpsFlowBrand.renderWordmark(el);
            return {
                defaults: ['', '  ', null, undefined, 'OPSFLOW', 'opsflow', ' OpsFlow '].map(OpsFlowBrand.isDefaultTitle),
                customs: ['某某科技发布平台', 'OpsFlow 发布平台'].map(OpsFlowBrand.isDefaultTitle),
                html: el.innerHTML
            };
        })()`);
        assert.deepStrictEqual(r.defaults, [true, true, true, true, true, true, true]);
        assert.deepStrictEqual(r.customs, [false, false]);
        assert.strictEqual(r.html, 'Ops<span class="brand-wordmark-accent">Flow</span>');
    });

    test('标签页标题：后缀取公共常量 \' - OpsFlow\'，切换语言后仍带这个后缀；dashboard.html 不再写死 OPSFLOW', async page => {
        await page.eval(`(__mountDashboard(), true)`);
        const r = await page.eval(`(() => {
            const suffix = OpsFlowBrand.TITLE_SUFFIX;
            setLocale('en');
            const en = document.title;
            setLocale('zh');
            const zh = document.title;
            const xhr = new XMLHttpRequest();
            xhr.open('GET', '/dashboard.html', false);
            xhr.send();
            return { suffix, en, zh, pageHasUpper: xhr.responseText.includes('OPSFLOW<') || xhr.responseText.includes("' - OPSFLOW'") };
        })()`);
        assert.strictEqual(r.suffix, ' - OpsFlow');
        assert.ok(r.en.endsWith(' - OpsFlow') && r.zh.endsWith(' - OpsFlow'), JSON.stringify(r));
        assert.strictEqual(r.pageHasUpper, false);
    });
});
