// 错误页（服务端按 error-page/error.html 渲染，见 ApiAwareErrorController）：
// 中文文案由服务端填好（其他 4xx 带具体类别，如「无权限」），只在界面语言不是中文时换成对应语言的文案；
// 「返回上一页」有历史记录时才显示。
(function initErrorPage() {
    const body = document.body;
    const kind = body.getAttribute('data-kind') || '4xx';
    const i18n = window.OpsFlowI18n;

    function setText(id, key) {
        const el = document.getElementById(id);
        if (el) el.textContent = i18n.t(key);
    }

    if (i18n && i18n.getLocale() !== 'zh') {
        setText('errorTitle', 'error.page.' + kind + '.title');
        setText('errorDesc', 'error.page.' + kind + '.desc');
        setText('errorHome', 'error.page.home');
        setText('errorBack', 'error.page.back');
        document.title = i18n.t('error.page.' + kind + '.title');
    }

    const back = document.getElementById('errorBack');
    if (back && window.history.length > 1) {
        back.hidden = false;
        back.addEventListener('click', () => window.history.back());
    }
})();
