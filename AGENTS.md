# PrototypeHub 后端

本仓提供可自托管的原型交付后端。先确认本次是审计、开发还是发行，核对涉及仓库的 Git 根、分支与已有差异。保留用户修改，独立扩展单独核查。审计只读。提交、推送、发布和部署按当前授权执行。

## 从任务入口开始

- 启动和装配看 bootstrap、根 pom.xml 与 bootstrap/pom.xml。基础构建须能独立运行。
- 账号、角色、菜单和配置看 modules/system-manager，日志看 components/logging-component。
- 项目、版本、预览、分享和评审看 modules/prototype-hub-manager，从 web 到 service，再按需看 entity、storage 和对应测试。基础通知看 modules/notification-manager。
- 接口看 doc/public/API.md，数据与迁移看 DATA.md，配置与运维看 CONFIGURATION.md、OPERATIONS.md。发行才读 RELEASE.md 和 open-source-export.json。按主题取相关章节。

## 必须保持

- 保留 WebFlux、EasyORM 和 R2DBC 的事务与非阻塞边界。耗时文件处理沿用现有调度方式。
- 区分项目、逻辑版本和不可变修订。写入注意幂等、并发版本、容量、软删与清理。数据库和文件需联合验证。
- 管理动作和项目成员范围都由服务端校验。内部预览与公开分享独立授权，保留隔离与撤销语义。敏感材料按 SECURITY.md 处理。

## 验证

根据影响选最近测试。跨模块、权限或数据改动检查 bootstrap 集成测试。完整检查按 CONTRIBUTING.md 使用 JDK 21 与 Maven Wrapper，涉及迁移或恢复再参照 doc/public/DEVELOPMENT.md 的隔离演练。记录实际执行、失败和未测范围。避免在用户数据上做验证。
