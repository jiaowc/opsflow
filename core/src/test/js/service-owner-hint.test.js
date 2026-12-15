'use strict';
/**
 * 服务表单「负责人」的说明：社区版没有群通知，写「仅用于展示和联系」；扩展（企业版）登记了说明且当前可用时换成扩展的。
 * fixture：fixtures/modal-layout.html（真实的 services.js）。
 */
const assert = require('node:assert');
const path = require('path');
const { suite } = require(path.join(__dirname, '..', '..', '..', '..', 'scripts', 'dev', 'frontend-test', 'suite'));

async function ownerHint(page, before) {
    return page.eval(`(async () => {
        currentUser = { authenticated: true, username: 'admin', permissions: ['*'] };
        window.hasPermission = () => true;
        window.notify = () => {};
        window.fetch = () => Promise.resolve(new Response('[]'));
        ${before || ''}
        document.getElementById('modalContainer').innerHTML = '';
        await Promise.resolve(showCreateServiceModal());
        await new Promise(r => setTimeout(r, 200));
        return document.getElementById('serviceOwnerSelect').closest('.form-item').querySelector('small').textContent.trim();
    })()`);
}

suite('服务：负责人说明', '/__test__/core/modal-layout.html', ({ test }) => {
    test('没有扩展（社区版）：仅用于展示和联系', async page => {
        assert.ok((await ownerHint(page)).startsWith('仅用于展示和联系'));
    });

    test('扩展登记了说明：可用时用扩展的，不可用或出错时用原来的', async page => {
        const register = available => `registerServiceFieldHint('ownerUserId', { available: ${available}, textKey: 'common.notSet' });`;
        assert.strictEqual(await ownerHint(page, register('() => true')), await page.eval(`t('common.notSet')`));
        assert.ok((await ownerHint(page, register('() => false'))).startsWith('仅用于展示和联系'));
        assert.ok((await ownerHint(page, register('() => { throw new Error("x"); }'))).startsWith('仅用于展示和联系'));
    });
});
