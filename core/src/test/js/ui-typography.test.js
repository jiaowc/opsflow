'use strict';
/**
 * 界面改版第 ① 批：字号与数字（style.css）。
 * - 页面标题 20/600、卡片标题 16/600、工作台指标数字 28（--fs-2xl）；
 * - 构建号、构建时间、耗时、阶段耗时用等宽字体（--font-mono）+ tabular-nums、不加粗。
 * fixture：fixtures/ui-tokens.html（只加载真实的 style.css，结构照抄页面和模块拼出的 HTML）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

/** 把 CSS 变量（或任意颜色值）换算成浏览器计算后的 rgb 字符串，便于和 getComputedStyle 比较 */
const COLOR_HELPER = `
    const probe = document.createElement('span');
    document.body.appendChild(probe);
    const color = v => { probe.style.color = ''; probe.style.color = v.startsWith('--') ? getComputedStyle(document.documentElement).getPropertyValue(v).trim() : v; return getComputedStyle(probe).color; };
    const css = (id, prop, pseudo) => getComputedStyle(document.getElementById(id), pseudo || null)[prop];
`;

suite('字号与数字', '/__test__/core/ui-tokens.html', ({ test }) => {
    test('字号：页面标题 20/600、卡片标题 16/600、工作台指标数字 28px 且等宽数字', async page => {
        const r = await page.eval(`(() => {
            ${COLOR_HELPER}
            return {
                title: [css('pageTitle', 'fontSize'), css('pageTitle', 'fontWeight')],
                card: [css('cardTitle', 'fontSize'), css('cardTitle', 'fontWeight')],
                kpi: [css('kpiValue', 'fontSize'), css('kpiValue', 'fontVariantNumeric')]
            };
        })()`);
        assert.deepStrictEqual(r, { title: ['20px', '600'], card: ['16px', '600'], kpi: ['28px', 'tabular-nums'] });
    });
    test('数字：构建号、构建时间、耗时、阶段耗时用等宽字体 + tabular-nums，不加粗', async page => {
        const r = await page.eval(`(() => {
            ${COLOR_HELPER}
            return ['buildNo', 'buildTime', 'buildDuration', 'stageDuration'].map(id => ({
                id, mono: /monospace/.test(css(id, 'fontFamily')), nums: css(id, 'fontVariantNumeric'), weight: Number(css(id, 'fontWeight'))
            }));
        })()`);
        for (const s of r) {
            assert.deepStrictEqual({ id: s.id, mono: s.mono, nums: s.nums, bold: s.weight >= 600 }, { id: s.id, mono: true, nums: 'tabular-nums', bold: false });
        }
    });
});
