// ============================================
// 核心页面路由表（唯一来源）
// - dashboard.html 头部脚本用它决定首屏显示哪个区块；core.js 用它生成路由、标题和进入页面时的加载动作
// - 加一个核心页面：这里加一行，dashboard.html 加菜单项和区块（#<section>-section），
//   i18n.js 加标题文案，DashboardController 加路径；node scripts/dev/check-routes.js 会核对这几处
// - 企业版等扩展页面不写在这里，由后端 UiExtension 声明、js/ui-extensions.js 调 registerSection 登记
//
// 字段：
//   section     页面标识，对应菜单的 data-section 和区块 #<section>-section
//   path        浏览器地址
//   titleKey    页面标题（浏览器标签）的 i18n key
//   loader      进入页面时调用的全局函数名
//   defaultTab  配置类页面：进入时激活的默认页签（没有已激活页签时），与 loader 二选一
//   aliases     旧地址，前端按同一页面处理（后端另有重定向）
//   aliasIntents 从某个旧地址进来时交给页面的动作：{ 旧地址: 动作 }，页面加载函数用 takeSectionIntent(section) 取一次；
//               这类旧地址后端转发到单页（不重定向），前端才知道是从哪个地址进来的
//   movedTabs   已搬到别的页面的旧页签：{ 旧页签: 新页面 section }，打开 <path>#<旧页签> 时改到新页面；
//               写成 'section#动作' 时同时把动作交给新页面（同 aliasIntents）
//   home        访问 / 或未知地址时显示的页面，只能有一个
//   menu        写 false 表示左侧菜单里没有这个页面，入口在别处（如铃铛下拉的「查看全部」）；没有菜单项时不按菜单的权限码拦截
// ============================================
window.OPSFLOW_CORE_ROUTES = Object.freeze([
    { section: 'statistics', path: '/statistics', titleKey: 'menu.statistics', loader: 'loadStatistics', home: true },
    // 「视图管理」已并进工作视图（页签栏的「管理视图」弹窗），旧地址进来时自动打开弹窗
    { section: 'pipeline', path: '/pipeline', titleKey: 'menu.pipeline', loader: 'loadPipelineJobsView',
        aliases: ['/pipeline-views'], aliasIntents: { '/pipeline-views': 'manage-views' } },
    { section: 'projects', path: '/projects', titleKey: 'menu.projects', loader: 'loadProjects' },
    { section: 'services', path: '/services', titleKey: 'menu.services', loader: 'loadServices' },
    { section: 'environments', path: '/environments', titleKey: 'menu.environments', loader: 'loadEnvironments' },
    { section: 'clusters', path: '/clusters', titleKey: 'menu.clusters', loader: 'loadClusters' },
    { section: 'nodes', path: '/nodes', titleKey: 'menu.nodes', loader: 'loadNodes' },
    { section: 'users', path: '/users', titleKey: 'menu.users', loader: 'loadUsersPage' },
    { section: 'pipeline-config', path: '/pipeline-config', titleKey: 'menu.pipelineConfig', defaultTab: 'step-def', aliases: ['/system'],
        movedTabs: { 'pipeline-view': 'pipeline#manage-views' } },
    { section: 'credentials-config', path: '/credentials', titleKey: 'menu.credentials', defaultTab: 'keychain' },
    { section: 'auth-config', path: '/authentication', titleKey: 'menu.auth', defaultTab: 'ldap', aliases: ['/ldap'] },
    { section: 'security-config', path: '/security', titleKey: 'menu.security', defaultTab: 'two-factor' },
    // 我的消息（站内信）：只能看和管理自己的消息，所有登录用户都能进；入口在铃铛下拉底部
    { section: 'inbox', path: '/inbox', titleKey: 'inbox.page.title', loader: 'loadInboxPage', menu: false }
].map(Object.freeze));
