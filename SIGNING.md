# 签名与分发档案

发布包用自签 keystore 签名。**这个 keystore 一旦丢失，已安装用户就再也收不到覆盖安装的更新**（包名相同、签名不同会被系统拒绝），请按下面的指纹核对并做好离线备份。

## 证书信息

| 项 | 值 |
| --- | --- |
| 文件 | `keystore/weft-release.jks`（不入库，`.gitignore` 已排除） |
| 类型 | PKCS12，单条 PrivateKeyEntry |
| 别名 | `weft` |
| 口令 | 见 `keystore/keystore.properties`（不入库），或构建时用 `-PweftStorePassword/-PweftKeyPassword` 传入 |
| 主体 | `CN=Weft, OU=waylondev, O=weft, L=Xi'an, ST=Shaanxi, C=CN` |
| 序列号 | `3d015969` |
| 算法 | `SHA384withRSA`，RSA 4096 |
| 有效期 | 2026-12-17 → 2054-05-04 |
| SHA-256 | `6A:D1:92:DF:4A:C0:74:C9:3F:52:C0:FB:E2:23:76:EC:A2:A8:5B:C0:7E:0A:44:7D:87:63:3D:A0:62:E6:3F:48` |
| SHA-1 | `D3:11:DD:44:44:E1:A5:0E:4D:A2:DE:22:1C:B4:42:03:9B:C8:1F:3D` |
| MD5 | `9bb59bf4e7d5d69924e8a09a2fd740e5` |

## APK 签名方案

`app/android-tv/build.gradle.kts` 的 `signingConfigs.release` 打开 **v2 + v3**（v4 关闭：那是增量安装用的，分发不需要）。
校验方式：

```bash
apksigner verify -v --print-certs app-android-tv-release.apk
# 期望：Verifies / v2=true / v3=true
zipalign -c -P 16 -v 4 app-android-tv-release.apk    # 期望：Verification successful
```

## 升级与上架的注意点

- **升级签名不能换**：任何重建 keystore 的念头都要先确认没有存量用户。
- 上 Google Play 时用 Play App Signing：上传密钥就是这份 keystore，平台会再签一次分发给用户。
- 国内应用商店不认自签证书，需要额外资质（软著、备案等），和证书本身无关。

## 备份清单（离线，至少两份）

1. `keystore/weft-release.jks`
2. `keystore/keystore.properties`（口令）
3. 本文件的指纹段（用来验证备份没有损坏）

校验备份是否可用的最快办法：

```bash
keytool -list -v -keystore weft-release.jks -alias weft | grep SHA256
# 与上表 SHA-256 一致即备份完好
```
