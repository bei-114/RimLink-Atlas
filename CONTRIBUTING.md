# 参与 RimLink Atlas 开发 / Contributing

欢迎用中文或英文提交问题和改进。两端会修改真实存档，复现问题请使用一对可丢弃的测试存档。

Issues and patches are welcome in Chinese or English. Reproduce issues with disposable saves. Both games write to their own saves.

## 报告问题 / Bug reports

- 注明两个游戏、Forge 和模组版本，以及是否启用了第三方模组。 / Include both game versions, the Forge and Atlas versions, and any relevant mods.
- 说明从哪一端操作，记录对应格子、预期结果和两边分别看到的现象。 / Identify the initiating game, coordinates, expected outcome and observed result in each game.
- 只附必要的脱敏日志片段。不要上传存档、完整邮箱、启动票据、账号、绝对路径或游戏文件。 / Share small redacted log excerpts. Omit saves, mailboxes, join tickets, account details, absolute paths and game files.

## 提交改动 / Patches

1. 先读 [构建说明](BUILDING.md) 和 [协议](PROTOCOL.md)。Run the [build checks](README.en.md) relevant to the components you change.
2. 变更通信格式时同时验证两端和旧版行为。For protocol changes, exercise both readers, old peers, duplicate and stale messages, and reconnects.
3. 简述测试环境和范围，区分模拟输入、回执回放和双开实测。Describe your test setup and distinguish simulated input, replayed responses and live dual-game tests.
4. 只提交有权分享的源码和测试数据。Only submit source and fixtures you can share. Keep compiled files, game assets and private captures out of commits.
