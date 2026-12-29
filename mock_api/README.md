# 演示用第三方标签接口

`server.py` 是零依赖的 Python 演示服务，默认监听 `0.0.0.0:18080`，仅用于测试打印助手。

```powershell
python mock_api\server.py 18080
```

接口：

- `GET /health`：返回服务状态与当前时间。
- `POST /api/tag`：接收 `{"epc":"...","device":"...","timestamp":...}`，返回演示标签字段。
- `GET /api/logs`：查看最近的请求记录。

设置环境变量 `MOCK_TOKEN` 后，接口要求 `Authorization: Bearer <token>`。

生成规则：

- EPC 末位十六进制为奇数 → 红脏；偶数 → 白脏；
- 标题为「红脏标签」或「白脏标签」；
- 二维码为 `https://trace.example.com/tag/<EPC>` 占位地址；
- 客户名「示例客户（模拟）」、电话「13800001234」均为假数据。

本服务没有数据库、鉴权用户、真实客户资料或生产持久化，不应直接作为正式业务接口上线。
