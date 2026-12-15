'use strict';
/**
 * 界面改版第 ① 批：设计变量和统一徽标（style.css）。
 * - 变量：新增 --fs-2xl（28px，工作台大数字）、--font-mono（等宽字体栈）、--warning、--danger-text、--neutral-soft / --neutral-text；
 * - 徽标：统一组件 .badge + tone-success/danger/warning/info/neutral，淡底深色字、不加粗；状态标签 .status-tag.is-on/off
 *   的颜色与同 tone 的 .badge 一致（不再写死色值）。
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

suite('设计变量与统一徽标', '/__test__/core/ui-tokens.html', ({ test }) => {
    test('变量：--fs-2xl 为 28px、--font-mono 是等宽字体栈，补齐 --warning、--danger-text、--neutral-soft、--neutral-text', async page => {
        const r = await page.eval(`(() => {
            const root = getComputedStyle(document.documentElement);
            return ['--fs-2xl', '--font-mono', '--warning', '--danger-text', '--neutral-soft', '--neutral-text'].map(v => root.getPropertyValue(v).trim());
        })()`);
        assert.strictEqual(r[0], '28px');
        assert.ok(/monospace/.test(r[1]), r[1]);
        r.slice(2).forEach((v, i) => assert.ok(v, ['--warning', '--danger-text', '--neutral-soft', '--neutral-text'][i] + ' 未定义'));
    });
    test('徽标：.badge 各 tone 淡底深色字、不加粗；状态标签与同 tone 的 .badge 颜色一致', async page => {
        const r = await page.eval(`(() => {
            ${COLOR_HELPER}
            const pair = id => [css(id, 'backgroundColor'), css(id, 'color')];
            return {
                weights: ['badgeSuccess', 'badgeDanger', 'badgeWarning', 'badgeInfo', 'badgeNeutral'].map(id => Number(css(id, 'fontWeight'))),
                success: pair('badgeSuccess'), danger: pair('badgeDanger'), warning: pair('badgeWarning'), info: pair('badgeInfo'), neutral: pair('badgeNeutral'),
                expect: {
                    success: [color('--success-soft'), color('--success-text')],
                    danger: [color('--danger-soft'), color('--danger-text')],
                    warning: [color('--warning-soft'), color('--warning-text')],
                    info: [color('--info-soft'), color('--info-text')],
                    neutral: [color('--neutral-soft'), color('--neutral-text')]
                },
                tagOn: pair('tagOn'), tagOff: pair('tagOff')
            };
        })()`);
        assert.ok(r.weights.every(w => w < 600), '徽标不加粗：' + r.weights);
        for (const tone of ['success', 'danger', 'warning', 'info', 'neutral']) {
            assert.deepStrictEqual(r[tone], r.expect[tone], tone);
        }
        assert.deepStrictEqual(r.tagOn, r.success, '.status-tag.is-on = .badge.tone-success');
        assert.deepStrictEqual(r.tagOff, r.neutral, '.status-tag.is-off = .badge.tone-neutral');
    });
});
