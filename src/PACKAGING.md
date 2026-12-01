# Windows EXE 打包

在项目目录运行：

```cmd
src\package.cmd
```

脚本读取 `target\untitled-1.0-SNAPSHOT.jar`，使用当前 Java 所在的 JDK 21 打包。JAR 需要先通过 Maven 的 package 操作生成。

打包结果：

```text
target\windows\ShieldwallHelper\
    ShieldwallHelper.exe
    app\
    runtime\
```

双击 `ShieldwallHelper.exe` 启动。便携版已经包含 Java 21，目标电脑无需安装 Java；发送给别人时需复制或压缩整个 `ShieldwallHelper` 文件夹，保留 `app` 和 `runtime`。

若默认输出目录已经存在，请保留或移走旧版，或者指定一个新的输出目录。第二个参数可指定 JDK 21 路径，例如：

```cmd
src\package.cmd target\windows-v2 D:\jdk21
```

程序包含必需的 `--enable-preview` 和 `--enable-native-access=ALL-UNNAMED` 启动参数。此脚本生成的是便携应用，目标平台为 64 位 Windows；游戏版本仍须与程序适配版本一致。

参考：[Oracle JDK 21 jpackage 文档](https://docs.oracle.com/en/java/javase/21/docs/specs/man/jpackage.html)。
