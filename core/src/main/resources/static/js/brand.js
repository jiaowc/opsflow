/**
 * 品牌公共函数（核心）：控制台、登录页左上角的字标和标签页标题后缀。
 * 页面结构：品牌区里依次是流水线图标 [data-brand-mark]、Logo 位 [data-brand-logo]（企业版填充）、字标 [data-brand-text]。
 *
 *   OpsFlowBrand.TITLE_SUFFIX            标签页标题后缀 ' - OpsFlow'
 *   OpsFlowBrand.pageTitle(name)         页面名 + 后缀；name 为空时只有产品名
 *   OpsFlowBrand.isDefaultTitle(title)   标题为空或忽略大小写等于 opsflow 视为默认（后端未设标题时返回 "OPSFLOW"）
 *   OpsFlowBrand.renderWordmark(el)      把 el 的内容换成双色字标 Ops<span class="brand-wordmark-accent">Flow</span>
 *
 * 字标不翻译（品牌名），不要给它加 data-i18n，否则切换语言时会被 applyI18n 重置。
 * 企业版自定义品牌（ext/branding）调用这里的函数，二次开发同样可以用。
 */
(function () {
    var NAME = 'OpsFlow';

    function isDefaultTitle(title) {
        var text = title == null ? '' : String(title).trim();
        return !text || text.toLowerCase() === NAME.toLowerCase();
    }

    function renderWordmark(el) {
        if (!el) return;
        var accent = document.createElement('span');
        accent.className = 'brand-wordmark-accent';
        accent.textContent = 'Flow';
        el.replaceChildren(document.createTextNode('Ops'), accent);
    }

    window.OpsFlowBrand = Object.freeze({
        NAME: NAME,
        TITLE_SUFFIX: ' - ' + NAME,
        pageTitle: function (name) {
            return name ? name + ' - ' + NAME : NAME;
        },
        isDefaultTitle: isDefaultTitle,
        renderWordmark: renderWordmark
    });
})();
