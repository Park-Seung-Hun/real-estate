plugins {
    java
    jacoco
    id("org.springframework.boot") version "4.1.2"
    id("info.solidsoft.pitest") version "1.19.0"
}

group = "estate"
version = "0.0.1-SNAPSHOT"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(25)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(platform(org.springframework.boot.gradle.plugin.SpringBootPlugin.BOM_COORDINATES))

    implementation("org.springframework.boot:spring-boot-starter-data-jpa")
    implementation("org.springframework.boot:spring-boot-starter-flyway")
    implementation("org.flywaydb:flyway-database-postgresql")
    implementation("org.postgresql:postgresql")

    // 원본 응답 파일 저장(S3 호환). HTTP 클라이언트는 JDK 기반 하나만 쓴다
    implementation(platform("software.amazon.awssdk:bom:2.59.4"))
    implementation("software.amazon.awssdk:s3") {
        exclude(group = "software.amazon.awssdk", module = "apache-client")
        exclude(group = "software.amazon.awssdk", module = "netty-nio-client")
    }
    implementation("software.amazon.awssdk:url-connection-client")

    implementation("org.springframework.boot:spring-boot-starter-webmvc")
    implementation("org.springframework.boot:spring-boot-starter-security-oauth2-client")
    implementation("org.springframework.boot:spring-boot-starter-session-jdbc")
    implementation("org.springframework.boot:spring-boot-starter-mail")

    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-testcontainers")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.boot:spring-boot-starter-security-test")
    testImplementation("no.nav.security:mock-oauth2-server:7.0.0")
    testImplementation("org.testcontainers:testcontainers-junit-jupiter")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.withType<Test> {
    useJUnitPlatform()
    // 개발 PC의 시간대가 Asia/Seoul이면 시간대를 빠뜨린 코드가 통과한다. 화면 테스트의 TZ=UTC와 같은 이유다
    systemProperty("user.timezone", "UTC")
}

// 테스트 가치 측정(scripts/test-value). 임계값과 빌드 실패 조건은 두지 않는다.
// JaCoCo는 아무 테스트도 실행하지 않는 운영 코드를 찾는 보고서다. ./gradlew test 한 번으로 build/reports/jacoco/test 에 만든다
jacoco {
    toolVersion = "0.8.14"
}

tasks.jacocoTestReport {
    reports {
        xml.required = true
        html.required = true
    }
}

tasks.test {
    finalizedBy(tasks.jacocoTestReport)
}

// 테스트 코드의 복사 블록(PMD CPD). 식별자와 리터럴이 달라도 같은 구조를 잡는다. scripts/test-value/dup-report 가 부른다
val cpdTool: Configuration by configurations.creating
dependencies {
    cpdTool("net.sourceforge.pmd:pmd-cli:7.30.0")
    cpdTool("net.sourceforge.pmd:pmd-java:7.30.0")
}
tasks.register<JavaExec>("cpd") {
    classpath = cpdTool
    mainClass = "net.sourceforge.pmd.cli.PmdCli"
    args(
        "cpd", "--language", "java", "--ignore-literals", "--ignore-identifiers", "--dir", providers.gradleProperty("cpd.dir").getOrElse("src/test/java"),
        "--minimum-tokens", providers.gradleProperty("cpd.min").getOrElse("80"),
        "--format", "csv_with_linecount_per_file", "--no-fail-on-violation",
    )
}

// PIT 변이 검증. 대상은 -Ppit.pkg(필수, 쉼표로 여럿), -Ppit.tests, -Ppit.name, -Ppit.threads, -Ppit.timeout, -Ppit.matrix 로 정한다.
// 직접 부르지 않고 scripts/test-value 를 거친다. 통합 테스트는 변이마다 컨텍스트를 다시 띄우므로 timeout을 크게 둔다
// (기본 4초에서는 시간 초과가 검출로 세어져 검출 비율이 부풀었다)
pitest {
    pitestVersion = "1.30.2"
    junit5PluginVersion = "1.2.3"
    // -Ppit.pkg가 없으면 PIT가 프로젝트 전체를 대상으로 잡아 몇 시간을 돌므로 미리 실패시킨다
    targetClasses = providers.gradleProperty("pit.pkg")
        .orElse(providers.provider<String> { throw GradleException("-Ppit.pkg 가 필요합니다. 예: -Ppit.pkg=estate.user.domain.*") })
        .map { v -> v.split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet().also { if (it.isEmpty()) throw GradleException("-Ppit.pkg 가 비어 있습니다") } }
    targetTests = providers.gradleProperty("pit.tests").map { it.split(",").toSet() }.orElse(setOf("estate.*"))
    outputFormats = setOf("XML", "HTML")
    fullMutationMatrix = providers.gradleProperty("pit.matrix").map { it.toBoolean() }.orElse(false)
    threads = providers.gradleProperty("pit.threads").map { it.toInt() }.orElse(2)
    timeoutConstInMillis = providers.gradleProperty("pit.timeout").map { it.toInt() }.orElse(30000)
    timestampedReports = false
    reportDir = layout.buildDirectory.dir(providers.gradleProperty("pit.name").map { "reports/pitest-$it" }.orElse("reports/pitest"))
}

val webDir = layout.projectDirectory.dir("web")
val skipWeb = providers.gradleProperty("skipWeb").isPresent

val npmCi = tasks.register<Exec>("npmCi") {
    workingDir = webDir.asFile
    commandLine("npm", "ci")
    inputs.files(webDir.file("package.json"), webDir.file("package-lock.json"))
    outputs.dir(webDir.dir("node_modules"))
    onlyIf { !skipWeb }
}

val npmBuild = tasks.register<Exec>("npmBuild") {
    dependsOn(npmCi)
    workingDir = webDir.asFile
    commandLine("npm", "run", "build")
    inputs.dir(webDir.dir("src"))
    inputs.files(
        webDir.file("index.html"),
        webDir.file("package.json"),
        webDir.file("package-lock.json"),
        webDir.file("vite.config.ts"),
    )
    // tsc --noEmit이 tests와 다른 설정 파일까지 검사하고, public은 dist로 복사된다
    inputs.files(fileTree(webDir) { include("tsconfig*.json", "*.config.ts", "tests/**", "public/**") })
    outputs.dir(webDir.dir("dist"))
    onlyIf { !skipWeb }
}

tasks.processResources {
    dependsOn(npmBuild)
    from(webDir.dir("dist")) { into("static") }
}
