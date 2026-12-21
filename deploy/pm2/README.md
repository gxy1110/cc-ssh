# 使用 pm2 运行静态单二进制 cc-ssh（Linux / iStoreOS）

1. 将对应架构的静态二进制文件（`cc-ssh-linux-amd64` 或 `cc-ssh-linux-arm64`）重命名为 `cc-ssh` 并放入本目录，赋予可执行权限：

```bash
chmod +x ./cc-ssh
mkdir -p ./data ./logs
```

2. 使用 `pm2` 启动并配置开机自启：

```bash
pm2 start ecosystem.config.js
pm2 save
pm2 startup
```

3. 常用运维命令：

```bash
pm2 status cc-ssh
pm2 logs cc-ssh
pm2 restart cc-ssh
```

> 提示：浏览器打开 `http://<设备IP>:2280` 初始化主密码后，建议在 **设置 -> 绑定机器密钥自动解锁** 中启用自动解锁，确保设备或 `pm2` 重启后局域网 MCP 服务无需人工重新解锁即可持续可用。
