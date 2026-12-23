<div align="center">

# 🏃 Trains Service

**Тренировочные сессии, прогресс и расчёт 1RM**

[![Java](https://img.shields.io/badge/Java-21-orange?logo=openjdk)](https://openjdk.org/)
[![Spring Boot](https://img.shields.io/badge/Spring%20Boot-4.0.10-brightgreen?logo=springboot)](https://spring.io/projects/spring-boot)
[![Spring Cloud](https://img.shields.io/badge/Spring%20Cloud-2025.1.5-6DB33F?logo=spring)](https://spring.io/projects/spring-cloud)
[![PostgreSQL](https://img.shields.io/badge/PostgreSQL-Flyway-4169E1?logo=postgresql)](https://www.postgresql.org/)
[![Kafka](https://img.shields.io/badge/Kafka-events-231F20?logo=apachekafka)](https://kafka.apache.org/)
[![Redis](https://img.shields.io/badge/Redis-cache-DC382D?logo=redis)](https://redis.io/)
[![CI](https://github.com/Maru3022/Trains-Service/actions/workflows/main.yml/badge.svg?branch=security%2Fk8s-readonly-runtime)](https://github.com/Maru3022/Trains-Service/actions/workflows/main.yml)
[![Security](https://github.com/Maru3022/Trains-Service/actions/workflows/security.yml/badge.svg?branch=security%2Fk8s-readonly-runtime)](https://github.com/Maru3022/Trains-Service/actions/workflows/security.yml)

[FitFlow overview](https://github.com/Maru3022/project-hub) · [Actions](https://github.com/Maru3022/Trains-Service/actions) · [Открытый PR](https://github.com/Maru3022/Trains-Service/pull/9)

</div>

---

## Навигация

- [Что делает сервис](#-что-делает-сервис)
- [Схема компонентов](#-схема-компонентов)
- [Инженерные решения](#-инженерные-решения)
- [API и события](#-api-и-события)
- [Запуск и тесты](#-запуск-и-тесты)
- [Мониторинг](#-мониторинг)

## 🎯 Что делает сервис

Trains Service работает с тренировками пользователя, прогрессом и расчётами:

- CRUD тренировок.
- Логирование выполненных подходов.
- Агрегированная статистика по количеству подходов и объёму нагрузки.
- Расчёт одноповторного максимума (1RM) по формуле Эпли.
- Saga-шаг создания персонального тренировочного кабинета.
- Публикация доменных событий через Outbox.

## 🧭 Схема компонентов

~~~mermaid
flowchart LR
    Client[Client / API Gateway] --> API[Trains Service]
    API --> PG[(PostgreSQL)]
    API --> Outbox[(Outbox table)]
    Outbox --> Kafka[(Kafka)]
    Saga[Saga Orchestrator] <--> Kafka
    API -. discovery .-> Eureka[Eureka Server]
    API --> Metrics[Actuator / Prometheus]
~~~

## ⚙️ Инженерные решения

**Claim-based Transactional Outbox** — poller выбирает ожидающие события с блокировкой строк и использует **FOR UPDATE SKIP LOCKED**. Это снижает риск того, что несколько реплик одновременно обработают одну запись. Зависшие записи в PROCESSING могут возвращаться в обработку по правилам poller.

**SQL aggregation** — статистика вычисляется на стороне БД, а не через загрузку всех записей в память приложения.

**Bench profile** — отдельный профиль позволяет запускать REST/JPA-нагрузку изолированно от Kafka и Redis, используя H2, если профиль и Maven-настройки активированы.

## 🔌 API и события

| Метод | Endpoint | Назначение |
|---|---|---|
| GET | **/api/trains** | Список тренировок |
| GET | **/api/trains/{id}** | Тренировка по ID |
| POST | **/api/trains** | Создание тренировки и outbox-событие |
| DELETE | **/api/trains/{id}** | Удаление тренировки и outbox-событие |
| GET | **/api/v1/calculator/1rm?weight=&reps=** | Расчёт 1RM |
| POST | **/api/progress/log** | Запись выполненного подхода |
| GET | **/api/v1/stats/summary** | Сводная статистика |

### Kafka

| Топик | Направление | Назначение |
|---|---|---|
| **saga-trains-command** | Consume | Команды создания/компенсации кабинета |
| **saga-trains-response** | Produce через Outbox | Ответ оркестратору |
| **train-events** | Produce через Outbox | События тренировок |

## 🚀 Запуск и тесты

**Требования:** JDK 21, Maven Wrapper. Для полного интеграционного сценария нужны PostgreSQL и Kafka; Redis используется в соответствии с профилем.

~~~bash
git clone https://github.com/Maru3022/Trains-Service.git
cd Trains-Service

# Полная Maven-проверка
./mvnw clean verify

# Локальный запуск
./mvnw spring-boot:run
~~~

Типовой порт сервиса — **8035**.

<details>
<summary><strong>Изолированный bench-профиль</strong></summary>

~~~bash
./mvnw -Pbench spring-boot:run -Dspring-boot.run.profiles=bench
~~~

Bench-профиль предназначен для локальных сравнительных измерений REST/JPA-слоя. Он исключает часть инфраструктурных компонентов и не показывает пропускную способность всей микросервисной системы.

</details>

## 📈 Мониторинг

Actuator публикует health/metrics endpoints согласно приложенной конфигурации. Для локального мониторинга доступен отдельный compose-файл:

~~~bash
docker compose -f monitoring/docker-compose.monitoring.yml up -d
~~~

Стандартные локальные адреса: Prometheus — **localhost:9090**, Grafana — **localhost:3000**. Изменяйте демонстрационные пароли до использования в общей среде.

## 🔗 Связанные сервисы

- [API Gateway](https://github.com/Maru3022/API_Gateway)
- [Eureka Server](https://github.com/Maru3022/Eureka-server)
- [Saga Orchestrator](https://github.com/Maru3022/Saga-Orchestrator)
- [Training Service](https://github.com/Maru3022/Training-Servive)
- [Nutrition Service](https://github.com/Maru3022/Training-Nutrition)
- [Notification Service](https://github.com/Maru3022/Training_Notification)

---

<sub>FitFlow Trains Service · Transactional Outbox · Kafka · PostgreSQL</sub>
