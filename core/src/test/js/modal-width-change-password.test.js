'use strict';
/**
 * 修改密码弹窗定宽 520（sm 档）：
 * - 首次登录弱口令强制改密（showChangePasswordModal(true)）与用户菜单「修改密码」（showChangePasswordModal()）共用一个弹窗，
 *   都带 .modal-sm，宽 520；
 * fixture：fixtures/delete-reject.html（加载了 core.js），测试浏览器窗口 1280 宽。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

async function open(page, force) {
    return page.eval(`(async () => {
        const old = document.getElementById('changePasswordModalHost');
        if (old) old.innerHTML = '';
        showChangePasswordModal(${force ? 'true' : ''});
        await new Promise(r => setTimeout(r, 100));
        const modal = document.querySelector('#changePasswordModalHost .modal');
        return {
            width: Math.round(modal.getBoundingClientRect().width),
            viewport: window.innerWidth,
            sizeClass: (modal.className.match(/\\bmodal-(sm|md|ml|lg|xl|full)\\b/) || [''])[0]
        };
    })()`);
}

const capped = (px, viewport) => Math.round(Math.min(px, viewport * 0.9));

suite('修改密码弹窗定宽 520', '/__test__/core/delete-reject.html', ({ test }) => {
    test('强制改密、主动改密：sm 档 520', async page => {
        for (const [force, label] of [[true, '强制改密'], [false, '主动改密']]) {
            const s = await open(page, force);
            assert.deepStrictEqual({ width: s.width, sizeClass: s.sizeClass },
                { width: capped(520, s.viewport), sizeClass: 'modal-sm' }, label + '：' + JSON.stringify(s));
        }
        assert.deepStrictEqual(page.errors(), []);
    });
});
