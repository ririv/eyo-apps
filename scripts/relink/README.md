# Eyo Android Full 的 SPAKE2 重新组合材料

配合相同版本、相同签名的原始 APK 使用。原包 SHA-256 见 `apk.sha256`。本材料提供不含 SPAKE2 的应用 DEX、未修改的库源码、构建文件和重新组合脚本。应用其余资源与原生代码直接取自原 APK，不需要 Eyo 私钥。允许为替换、修改该库及调试此类修改而重新组合及逆向工程，不限制相关许可证赋予的权利。

## 源码

- [SPAKE2-Java 2.2.1](https://github.com/MuntashirAkon/spake2-java/tree/7615ddd680b990e14513ebb66eac4cb0dbf82464)，Android 模块，Copyright 2021 Muntashir Al-Islam。
- spake2-c 子模块版本 `0d15933e5ba3e662cb01245a7ac0dc9fca3eac31` 已包含在源码中。
- 许可文本见 `spake2-java/LICENSE`、`spake2-java/android/src/main/cpp/spake2-c/LICENSE`、`GPL-3.0.txt` 及各源文件头。应用其他归属和许可见 APK 内的 `assets/THIRD_PARTY_NOTICES.txt`。

## 重新组合

准备 Python 3.11+、JDK 17 或 21、Android SDK（平台 35、Build Tools 35 和 36、NDK、CMake），设置 ANDROID_HOME，把 Build Tools 36 加入 PATH。在本目录修改库源码后执行：

```sh
(cd spake2-java && sh gradlew :android:assembleRelease)
python3 relink.py Eyo-arm64-v8a.apk spake2-java/android/build/outputs/aar/android-release.aar rebuilt.apk
apksigner sign --ks 你自己的密钥库.p12 --out rebuilt-signed.apk rebuilt.apk
apksigner verify --verbose rebuilt-signed.apk
```

也可以提供自行构建、接口兼容的 AAR，需包含 classes.jar 和 jni/arm64-v8a/libspake2.so。脚本针对原库的无资源结构，替换 Java 和原生库，不合并新增资源或清单。签名不同时不能覆盖安装，请在独立测试设备上使用 `adb install rebuilt-signed.apk`。
