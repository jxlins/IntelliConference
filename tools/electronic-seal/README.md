# ElectronicSealTool

PDF可视化盖章工具，运行时不需要启动会议系统、数据库或Redis。

## 构建

```powershell
mvn clean package
```

构建结果：`target/ElectronicSealTool.jar`。

## 直接生成电子章图片

```powershell
java -jar ElectronicSealTool.jar generate `
  --output seal.png `
  --name "智能教育国际会议组委会" `
  --center "电子专用章"
```

## 给PDF盖章

```powershell
java -jar ElectronicSealTool.jar stamp `
  --input input.pdf `
  --output stamped.pdf `
  --name "智能教育国际会议组委会" `
  --page last `
  --position bottom-right `
  --size 120 `
  --opacity 0.82
```

使用已有透明PNG印章时增加：`--seal-image seal.png`。

该工具添加的是可视化印章图层，不包含CA证书签名、时间戳或签名有效性校验。
