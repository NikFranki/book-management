# 项目协作约定

- 项目由 Spring Boot Java 后端和 `frontend/` 下的 Next.js 前端组成；分别遵循根目录与 `frontend/AGENTS.md` 的说明。
- 修改前先读相关实现和配置；尽量沿用现有结构，避免无关重构或新增依赖。
- 数据库结构以 `src/main/resources/schema.sql` 为准；运行配置见 `src/main/resources/application.yaml` 和本地可选配置 `application-local.yaml`。不要把密码、令牌等密钥提交到仓库。
- 借阅申请、审批、Redis 热门书籍缓存和 RabbitMQ 通知的当前实现，以 `borrowing/`、`book/PopularBooksCache.java`、`notification/` 下的代码为准；不要在本文件重复维护流程细节。
- 常用命令：后端 `./mvnw verify`；前端在 `frontend/` 运行 `npm run lint`、`npm run build`。除非用户要求或任务需要，不主动运行测试/构建。
