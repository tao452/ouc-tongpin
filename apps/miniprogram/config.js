// 本地演示：baseURL 指向 infra/docker-compose.local.yml 起的 nginx 网关。
// 手机扫码预览时 127.0.0.1 指向手机自身，必须用电脑在局域网中的 IP；
// 电脑换网络后需同步更新 baseURL（ipconfig 查 WLAN IPv4）。
// 微信开发者工具需勾选「不校验合法域名、web-view、TLS 版本以及 HTTPS 证书」才能访问 http。
//
// localDemo=true 时 app.js 不调用 wx.login，而是把本地保存的 localDemoAccount
// 当成登录 code 发给 /api/auth/login；服务端 WX_MOCK_ENABLED=true 会把任意 code
// 稳定映射成一个 openid：已预置的 code 登录对应演示同学，未预置的 code 自动新建用户。
// 因此「换账号」= 换一个 code，「我的 → 本地体验账号」里可任选或自定义。
// 只有需要真机真实微信登录时才改回 false，并确保服务端配置真实微信凭证。
module.exports = {
  baseURL: 'http://127.0.0.1:18080',
  localDemo: true,
  demoAccounts: [
    { code: 'local-buddy-a', name: '海大同学', hint: '篮球 / 看海 / 电影 · 已认证' },
    { code: 'local-buddy-b', name: '林沐同学', hint: '篮球 / 看海 / 摄影 · 已认证' },
    { code: 'local-buddy-c', name: '陈同学', hint: '美食 / 摄影 / 电影 · 已认证' },
    { code: 'local-buddy-d', name: '周同学', hint: '阅读 / 自习 / 电影 · 已认证' },
    { code: 'local-buddy-e', name: '李同学', hint: '散步 / 看海 / 摄影 · 已认证' },
    { code: 'local-buddy-f', name: '赵同学', hint: '羽毛球 / 电影 / 美食 · 已认证' },
    { code: 'local-buddy-g', name: '孙同学', hint: '跑步 / 篮球 / 美食 · 已认证' },
    { code: 'local-buddy-h', name: '吴同学', hint: '自习 / 阅读 / 咖啡 · 已认证' },
    { code: 'local-buddy-i', name: '郑同学', hint: '美食 / 奶茶 / 摄影 · 已认证' },
    { code: 'local-buddy-j', name: '王同学', hint: '桌游 / 电影 / 游戏 · 待认证' },
    { code: 'local-buddy-k', name: '马同学', hint: '羽毛球 / 跑步 / 美食 · 已认证' },
    { code: 'local-buddy-l', name: '刘同学', hint: '看海 / 散步 / 摄影 · 已认证' },
    { code: 'local-buddy-m', name: '何同学', hint: '阅读 / 电影 / 咖啡 · 待认证' },
    { code: 'local-buddy-n', name: '高同学', hint: '编程 / 自习 / 桌游 · 已认证' },
  ],
};
