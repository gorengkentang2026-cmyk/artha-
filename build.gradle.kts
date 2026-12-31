     val buildNum = System.getenv("BUILD_NUMBER")?.toIntOrNull() ?: 1
     versionCode = buildNum
     versionName = "1.0.$buildNum"
