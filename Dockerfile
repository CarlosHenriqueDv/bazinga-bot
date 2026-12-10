# Etapa 1: compila com Maven + JDK 25
FROM maven:3.9-eclipse-temurin-25 AS build
WORKDIR /src
# Baixa as dependências antes de copiar o código, para o Docker reaproveitar essa camada
COPY pom.xml .
RUN mvn -B -q dependency:go-offline
COPY src ./src
RUN mvn -B -q package

# Etapa 2: só o JRE e o jar
FROM eclipse-temurin:25-jre
RUN useradd --system --no-create-home --uid 10001 bazinga
WORKDIR /app
COPY --from=build /src/target/bazinga-bot.jar app.jar
# Pasta dos pedidos pendentes (pending.json). Criada aqui, com dono bazinga, para o volume
# nomeado nascer com a mesma permissão: o bot roda sem root e precisa gravar nela.
RUN mkdir /app/data && chown bazinga /app/data
VOLUME /app/data
USER bazinga
ENTRYPOINT ["java", "-XX:MaxRAMPercentage=75", "-jar", "app.jar"]
