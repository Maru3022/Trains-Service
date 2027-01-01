<div align="center">

# 📈 Trains Service

**Тренировочные записи, логирование подходов и спортивная статистика.**

[FitFlow overview](https://github.com/Maru3022/project-hub) · [GitHub Actions](https://github.com/Maru3022/Trains-Service/actions)

![Java 21](https://img.shields.io/badge/Java-21-orange?logo=openjdk)
![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.1.4-6DB33F?logo=springboot)
![PostgreSQL](https://img.shields.io/badge/PostgreSQL-Flyway-4169E1?logo=postgresql)
![Kafka](https://img.shields.io/badge/Kafka-Outbox-231F20?logo=apachekafka)
![Prometheus](https://img.shields.io/badge/Prometheus-metrics-E6522C?logo=prometheus)
![Kubernetes](https://img.shields.io/badge/Kubernetes-ready-326CE5?logo=kubernetes)

</div>

---

## 🧠 Назначение

Trains Service отвечает за тренировочные записи и показатели физического прогресса: CRUD тренировок, логирование подходов, агрегированную статистику и расчёт одноповторного максимума (1RM). В распределённом процессе регистрации пользователя реализует шаг **TRAINS** — создание персонального маркера кабинета.

> В названии Trains имеется в виду training/training log, а не железнодорожная тематика.

## 🧭 Содержание

- [Возможности](#-возможности)
- [Архитектура](#-архитектура-и-события)
- [API](#-api)
- [Технологии](#-технологический-стек)
- [Запуск и мониторинг](#-локальный-запуск-и-мониторинг)
- [FitFlow](#-экосистема-fitflow)

## 🚀 Возможности

| Область | Описание |
|---|---|
| Тренировки | Создание, получение и удаление тренировочных записей |
| 1RM | Расчёт одноповторного максимума по формуле Эпли |
| Прогресс | Запись подходов, повторений и веса |
| Статистика | Количество подходов и суммарный тоннаж |
| Saga | Идемпотентный шаг создания/компенсации персонального кабинета |
| Events | Публикация доменных событий через Transactional Outbox |

## 🗺 Архитектура и события

```mermaid
flowchart LR
    Client[Клиент / API Gateway] --> API[Trains Service]
    API --> DB[(PostgreSQL)]
    API --> Outbox[Transactional Outbox]
    Outbox --> Kafka{{Kafka}}
    Saga[Saga Orchestrator] <--> |commands / responses| Kafka
    API --> Metrics[Actuator / Micrometer]
    Metrics --> Prom[Prometheus]
    Prom --> Grafana[Grafana]
```

### Transactional Outbox

Исходящее событие сначала сохраняется в БД вместе с бизнес-изменением. Фоновый poller забирает записи с безопасным claim-based механизмом и публикует их в Kafka. Такой подход снижает риск повторной публикации одной записи несколькими обработчиками.

### Kafka topics

| Topic | Направление | Назначение |
|---|---|---|
| saga-trains-command | Consume | Команды создания/компенсации кабинета |
| saga-trains-response | Produce via Outbox | Ответ Saga Orchestrator |
| train-events | Produce via Outbox | События создания и удаления тренировки |

## 🔌 API

| Метод | Endpoint | Назначение / доступ |
|---|---|---|
| GET | `/api/v1/plans` | Список планов пользователя; требуется `X-User-Id` |
| GET | `/api/v1/plans/{id}` | План по ID; требуется `X-User-Id` |
| POST | `/api/v1/plans` | Создать план и запланировать событие; требуется `X-User-Id` |
| DELETE | `/api/v1/plans/{id}` | Удалить план и запланировать событие; требуется `X-User-Id` |
| GET | `/api/v1/calculator/1rm?weight=&reps=` | Рассчитать 1RM |
| POST | `/api/v1/progress/log` | Записать подход; требуется `X-User-Id` |
| GET | `/api/v1/stats/summary` | Сводная статистика; требуется `X-User-Id` |

В user-scoped операциях сервис читает пользователя из заголовка `X-User-Id`. В общей схеме FitFlow этот заголовок формируется доверенным API Gateway после проверки JWT.

Формула Эпли для оценки 1RM:

```text
1RM = weight × (1 + reps / 30)
```

Swagger UI доступен на /swagger-ui.html, OpenAPI specification — на /api-docs.

## 🧰 Технологический стек

| Слой | Технологии |
|---|---|
| Runtime | Java 21, Spring Boot 4.1.4 |
| Persistence | PostgreSQL, Flyway |
| Messaging | Apache Kafka, Spring Kafka, Transactional Outbox |
| Discovery | Netflix Eureka Client |
| Observability | Actuator, Micrometer, Prometheus, Grafana |
| Testing | JUnit 5, Mockito, Spring Kafka Test, H2 |
| Quality gate | JaCoCo, порог покрытия строк 80% в текущей конфигурации |
| Delivery | Docker, Kubernetes, Kustomize, GitHub Actions |

## ⚡ Локальный запуск и мониторинг

### Требования

JDK 21+, Maven Wrapper, PostgreSQL и Kafka. Redis используется как дополнительная интеграция согласно конфигурации приложения.

### Переменные окружения

```dotenv
DB_HOST=localhost
DB_PORT=5444
DB_NAME=trains_db
DB_USERNAME=trains_user
DB_PASSWORD=
SPRING_KAFKA_BOOTSTRAP_SERVERS=localhost:9092
REDIS_HOST=localhost
REDIS_PORT=6379
SERVER_PORT=8035
```

### Сборка и тесты

```bash
./mvnw clean verify
```

### Запуск

```bash
./mvnw spring-boot:run
```

Сервис по умолчанию использует порт **8035**.

| Что проверить | URL |
|---|---|
| Health | http://localhost:8035/actuator/health |
| Prometheus | http://localhost:8035/actuator/prometheus |

<details>
<summary><strong>Локальный bench-профиль</strong></summary>

```bash
./mvnw -Pbench spring-boot:run -Dspring-boot.run.profiles=bench
```

Для отдельного monitoring stack:

```bash
docker compose -f monitoring/docker-compose.monitoring.yml up -d
```

Prometheus — localhost:9090, Grafana — localhost:3000.

</details>

## 🔗 Экосистема FitFlow

| Репозиторий | Роль |
|---|---|
| [project-hub](https://github.com/Maru3022/project-hub) | Общая архитектура |
| [API_Gateway](https://github.com/Maru3022/API_Gateway) | Входной шлюз |
| [Eureka-server](https://github.com/Maru3022/Eureka-server) | Реестр сервисов |
| [Saga-Orchestrator](https://github.com/Maru3022/Saga-Orchestrator) | Управление распределённым процессом |
| [Training-Servive](https://github.com/Maru3022/Training-Servive) | Тренировки и упражнения |
| [Training-Nutrition](https://github.com/Maru3022/Training-Nutrition) | Дневник питания |
| [Training_Notification](https://github.com/Maru3022/Training_Notification) | Уведомления |
| [Recommendation-Service](https://github.com/Maru3022/Recommendation-Service) | Рекомендации и лента |
| [fitflow-local](https://github.com/Maru3022/fitflow-local) | Полная локальная среда |

---

<p align="center"><sub>Trains Service · записи → события → показатели прогресса</sub></p>


## Текущая конфигурация сборки

| Параметр | Версия в текущем `main` |
|---|---|
| Java | 21 |
| Spring Boot | 4.1.4 |
| Spring Cloud | 2025.1.5 |

Источник истины для этих значений — `pom.xml` текущей ветки. Интеграционный runtime FitFlow может закреплять отдельный проверенный commit сервиса в `fitflow-local/runtime-manifest.json`; такой pin не меняет версию default branch этого репозитория.
