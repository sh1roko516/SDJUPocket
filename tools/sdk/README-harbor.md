# 用海港学院示例验证学校适配器

[海港学院测试](../../app/src/harborTest/java/com/sh1roko/sdjupocket/di/HarborSchoolTest.kt)使用虚构校历、公告和保留域名，离线运行。它将单独编译的 Kotlin/JVM 适配器接入主应用的学校选择、资讯服务、课表读取接口和备份校验。测试里的两个学校使用同一个账号。生产应用仍只注册上海电机学院。

## 构建示例

使用 JDK 21。在已审核的 [SDJUPocket-SDK](https://github.com/sh1roko516/SDJUPocket-SDK) 根目录运行下列命令。示例依赖 SDK 发布到本地的接口，输出目录应当尚不存在。Windows 请将 `./gradlew` 换成 `.\gradlew.bat`。

```sh
./gradlew :adapter-api:publish
python -B tools/create_school.py --out build/harbor
cd build/harbor
./gradlew check publish
```

## 由主应用验证

回到口袋电机主仓根目录。以下路径假设两个仓库位于同一父目录，亦可传入绝对路径。测试会直接运行 JAR 内的 JVM 代码，只使用从已审核源码构建的示例。请选择普通运行包，源码包与包含重复接口的包均不适用。

```sh
./gradlew :app:testDebugUnitTest -PharborAdapterJar=../SDJUPocket-SDK/build/harbor/build/libs/harbor-adapter-0.2.0.jar --tests '*HarborSchoolTest'
```

预期五个用例均通过。

1. 在同一次学校选择中切换资讯与课表。切走再切回后，旧请求、旧文章句柄失效，已缓存的标题可在不刷新时读取。不支持的栏目不访问数据源。
2. 按海港学院的本地日期读取课表，校验备份学期并投影到离线周视图，保留真实起止时间。整个过程仅读取一次原始课表。
3. 用第三学期的第六时段检验校历和手动规则。恢复后仍在 19:00 至 19:45 上课，离线读取不访问教务。上海电机学院的双学期校历拒绝这份记录。
4. 海港学院只声明课表和资讯。确认校园卡、用电、预约、地图和教务入口不可用，学习通和菜鸟仍能独立使用。回到上海电机学院后恢复可用范围，保留手动停用的组件。
5. 课表来源的展示顺序和可用性随学校变化。海港学院把手动课表排在首位、暂停 ICS 导入，新学期的默认选择仍是教务。读取目录不会触发登录或查询，切回上海电机学院后恢复原目录。

`harborAdapterJar` 只影响本地单元测试。默认构建不读取 SDK 旁仓，APK 不包含该示例。示例使用东京时区、三个学期和六个时段，休息日为周五和周六。本测试不涵盖真实学校认证、线上请求或原生模块的应用内更新。
