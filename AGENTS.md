# 口袋电机开发流程

- 当前开发基线是 `origin/release/v0.4.x`。`release/v0.1.x` 用于旧版维护，`main` 用于正式发布。
- 每个独立请求先抓取远端最新状态，从开发基线创建独立分支，例如 `git switch --no-track -c feat/example origin/release/v0.4.x`。同一请求的后续修改留在原工作分支。
- 在 `CHANGELOG.md` 的「未发布」中记录详细变化，按[开发规范](docs/DEVELOPMENT-STANDARDS.md)做本地验证。按范围提交，每次提交后推送工作分支。默认不查询、轮询或等待远程 CI。
- 汇报修改及验证结果，等用户明确确认后再创建面向 `release/v0.4.x` 的 PR，使用 Squash and merge。推送分支不代表用户已确认。
- 仅在用户要求发布时整理版本和面向用户的更新日志，按[贡献指南](CONTRIBUTION.md#分支与合并)完成发布准备。从版本分支向 `main` 创建发布 PR，使用 Create a merge commit。以该合并提交为准构建、正式签名、打标签和发布，保留版本分支。
