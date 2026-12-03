# 研席 Java 主服务镜像
FROM eclipse-temurin:17-jre

WORKDIR /app

# 直接 COPY 已打好的 fat jar（项目里 target/ 已有）
COPY target/yanxi-backend-0.0.1-SNAPSHOT.jar app.jar

EXPOSE 8081

ENTRYPOINT ["java", "-jar", "app.jar"]
