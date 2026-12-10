import org.jetbrains.kotlin.gradle.plugin.getKotlinPluginVersion

// Build-time only: the dependency-check plugin classpath pulls vulnerable releases of these
// libraries (GitHub advisories, HIGH/MEDIUM). Raise them to the patched versions; nothing here goes
// into the application jar.
buildscript {
	dependencies {
		classpath(platform("com.fasterxml.jackson:jackson-bom:2.22.4"))
		constraints {
			classpath("com.google.guava:guava:33.8.0-jre")
			classpath("org.jsoup:jsoup:1.24.1")
			classpath("org.json:json:20260814")
		}
	}
}

plugins {
	id("jacoco")
	kotlin("jvm") version "2.4.21"
	kotlin("plugin.spring") version "2.4.21"
	id("org.springframework.boot") version "4.1.2"
	id("io.spring.dependency-management") version "1.1.7"
	id("org.owasp.dependencycheck") version "13.0.0"
}

group = "br.andrew"
// Permite `./gradlew assemble -Pversion=1.2.3` no workflow de release.
version = if (project.hasProperty("version")) project.property("version") as String else "0.0.1-SNAPSHOT"

java {
	toolchain {
		languageVersion = JavaLanguageVersion.of(25)
	}
}

repositories {
	mavenCentral()
}

// Varredura de vulnerabilidades das dependencias (OWASP dependency-check), executada no
// workflow de teste. Falha o build com CVSS >= 7. A chave da NVD vem da env NVD_API_KEY
// (opcional; sem ela o download da base e mais lento).
dependencyCheck {
	failBuildOnCVSS = 7.0f
	failOnError = true
	skipTestGroups = false
	formats = listOf("HTML", "JSON")
	// So falsos positivos de CPE, cada um justificado no proprio arquivo.
	suppressionFile = "config/dependency-check-suppressions.xml"
	System.getenv("NVD_API_KEY")?.takeIf { it.isNotBlank() }?.let { nvd.apiKey = it }
	// No CI a base e atualizada em um passo proprio (dependencyCheckUpdate) e a analise roda com
	// -PnvdAutoUpdate=false, para o cache so ser salvo apos uma atualizacao completa.
	providers.gradleProperty("nvdAutoUpdate").orNull?.let { autoUpdate = it.toBoolean() }
}

dependencies {
	implementation("org.springframework.boot:spring-boot-starter-actuator")
	implementation("org.springframework.boot:spring-boot-starter-jdbc")
	implementation("org.springframework.boot:spring-boot-starter-webmvc")
	implementation("org.jetbrains.kotlin:kotlin-reflect")
	implementation("tools.jackson.module:jackson-module-kotlin")

	// Parser SQL usado para garantir que a instrucao e, de fato, um SELECT.
	implementation("com.github.jsqlparser:jsqlparser:5.4")
	// Driver JDBC do SAP HANA (equivalente JVM do driver ODBC HDBODBC).
	runtimeOnly("com.sap.cloud.db.jdbc:ngdbc:2.30.11")

	developmentOnly("org.springframework.boot:spring-boot-devtools")
	testImplementation("org.springframework.boot:spring-boot-starter-actuator-test")
	testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
	testImplementation("org.junit.jupiter:junit-jupiter")
	testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
	testImplementation("com.h2database:h2")
	testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

kotlin {
	compilerOptions {
		freeCompilerArgs.addAll("-Xjsr305=strict")
	}
}

// O plugin Kotlin cria a kotlinAbiValidationCompatClasspath (validacao de ABI, nao usada aqui) com
// kotlin-build-tools-impl "strictly 2.4.0", versao com CVE-2026-53914 (corrigida na 2.4.20). Nao vai
// para o jar, mas o dependency-check analisa a configuracao; alinhamos com o compilador do projeto.
configurations.matching { it.name == "kotlinAbiValidationCompatClasspath" }.configureEach {
	resolutionStrategy.dependencySubstitution {
		listOf("kotlin-build-tools-impl", "kotlin-build-tools-cri-impl", "kotlin-compiler-runner").forEach {
			substitute(module("org.jetbrains.kotlin:$it"))
				.using(module("org.jetbrains.kotlin:$it:${getKotlinPluginVersion()}"))
				.because("CVE-2026-53914: build tools < 2.4.20")
		}
	}
}

tasks.withType<Test> {
	useJUnitPlatform()
}

// `./gradlew bootRun` ativa o perfil `local` automaticamente, lendo o
// application-local.yaml da raiz (ignorado pelo git). Assim o arquivo
// versionado nunca precisa conter senha.
tasks.named<org.springframework.boot.gradle.tasks.run.BootRun>("bootRun") {
	systemProperty("spring.profiles.active", "local")
}

// Relatorio de cobertura consumido pelo workflow de teste (.github/workflows/test.yml).
// O ReportGenerator la espera o XML em build/jacoco.xml.
tasks.named("jacocoTestReport", JacocoReport::class) {
	dependsOn(tasks.withType<Test>())
	group = "Reporting"
	reports {
		html.required.set(true)
		xml.required.set(true)
		csv.required.set(false)
		html.outputLocation.set(layout.buildDirectory.dir("jacocoHtml"))
		xml.outputLocation.set(layout.buildDirectory.file("jacoco.xml"))
	}
	classDirectories.from(
		files(classDirectories.files.map {
			fileTree(it) { exclude("**/*Test*.*") }
		})
	)
}
