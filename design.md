# 設計書: Spring Boot + OpenTelemetry + Tempo + Grafana 観測可能性基盤

## 1. 概要

本設計書は、Spring Boot アプリケーションの分散トレーシングおよびログ収集を目的とした観測可能性（Observability）基盤の構成を定義する。

---

## 2. システム構成

### 2.1 コンポーネント一覧

| コンポーネント | イメージ | バージョン | 役割 |
|---|---|---|---|
| Spring Boot App | カスタムビルド | 3.4.4 | アプリケーション本体 |
| OTel Collector | otel/opentelemetry-collector-contrib | 0.145.0 | テレメトリデータの受信・加工・転送 |
| Grafana Tempo | grafana/tempo | 2.10.10 | 分散トレースのストレージ・クエリエンジン |
| Grafana Loki | grafana/loki | 3.6.7 | ログの収集・クエリエンジン |
| Grafana | grafana/grafana | 11.6.0 | 可視化ダッシュボード |

### 2.2 データフロー図

```
┌──────────────────────────────────────────────────────────────────────┐
│                        Docker Network: observability                  │
│                                                                       │
│  ┌─────────────────┐   OTLP/gRPC    ┌────────────────────────────┐  │
│  │  Spring Boot    │  ─────────────▶│    OTel Collector          │  │
│  │  Application    │   :4317        │    (0.145.0)               │  │
│  │                 │                │                            │  │
│  │  ・Traces       │                │  Receivers:                │  │
│  │  ・Logs         │                │    otlp (gRPC/HTTP)        │  │
│  └─────────────────┘                │                            │  │
│                                     │  Processors:               │  │
│                                     │    memory_limiter          │  │
│                                     │    batch                   │  │
│                                     │    resource                │  │
│                                     │                            │  │
│                                     │  Exporters:                │  │
│                                     │    otlp/tempo  → Tempo     │  │
│                                     │    loki        → Loki      │  │
│                                     └────────────────────────────┘  │
│                                          │               │           │
│                                OTLP/gRPC │    HTTP Push  │           │
│                                          ▼               ▼           │
│                              ┌──────────────┐  ┌──────────────┐     │
│                              │    Tempo     │  │    Loki      │     │
│                              │  (2.10.10)   │  │   (3.6.7)    │     │
│                              │              │  │              │     │
│                              │  :3200 HTTP  │  │  :3100 HTTP  │     │
│                              └──────────────┘  └──────────────┘     │
│                                    │                 │               │
│                              Query │           Query │               │
│                                    ▼                 ▼               │
│                              ┌──────────────────────────────────┐   │
│                              │          Grafana (11.6.0)        │   │
│                              │                                  │   │
│                              │  DataSources:                    │   │
│                              │    - Tempo (トレース検索)         │   │
│                              │    - Loki  (ログ検索)            │   │
│                              │                                  │   │
│                              │  :3000 HTTP                      │   │
│                              └──────────────────────────────────┘   │
└──────────────────────────────────────────────────────────────────────┘
```

---

## 3. 各コンポーネント詳細設計

### 3.1 Spring Boot Application

#### 計装方法

Spring Boot 3.x の Micrometer Tracing（OpenTelemetry bridge）を利用し、コードの変更を最小化する。

| 項目 | 設定値 |
|---|---|
| サンプリング率 | 1.0（開発環境：全件） |
| Export 先 | OTel Collector（OTLP gRPC :4317） |
| トレース対象 | Spring MVC の全 HTTP リクエスト（自動計装） |
| ログ形式 | MDC 経由で `traceId`, `spanId` を付与 |

#### 主要依存ライブラリ

```
spring-boot-starter-web
spring-boot-starter-actuator
micrometer-tracing-bridge-otel       ← Micrometer → OTel ブリッジ
opentelemetry-exporter-otlp          ← OTLP エクスポーター
```

---

### 3.2 OpenTelemetry Collector

テレメトリデータの **受信・加工・ルーティング** を担うエージェント。

#### パイプライン構成

```
[Traces Pipeline]
  otlp receiver → memory_limiter → batch → otlp/tempo exporter

[Logs Pipeline]
  otlp receiver → memory_limiter → resource processor → batch → loki exporter
```

#### Processor 設計

| Processor | 目的 | 設定 |
|---|---|---|
| `memory_limiter` | メモリ過消費防止 | 上限 512MiB、スパイク 128MiB |
| `batch` | 効率的な一括送信 | timeout=1s, batch_size=1024 |
| `resource` | Loki ラベル定義 | `service.name`, `service.version`, `deployment.environment` をラベル化 |

---

### 3.3 Grafana Tempo

分散トレースの **保存・検索** バックエンド。

#### ストレージ構成（開発環境: ローカルディスク）

| 項目 | 設定 |
|---|---|
| WAL パス | `/tmp/tempo/wal` |
| ブロックパス | `/tmp/tempo/blocks` |
| ブロック保持期間 | 24時間 |
| 受信プロトコル | OTLP gRPC (:4317) / HTTP (:4318) |

> **本番環境では** オブジェクトストレージ（S3, GCS 等）への切り替えを推奨。

#### メトリクスジェネレーター

Tempo の `metrics_generator` を有効化することで、トレースデータから以下のメトリクスを自動生成する。

- `service-graphs`: サービス間のリクエスト数・エラー率・レイテンシ
- `span-metrics`: スパン単位のメトリクス

---

### 3.4 Grafana Loki

ログの **収集・検索** バックエンド。

| 項目 | 設定 |
|---|---|
| ストレージ | ローカルファイルシステム（`/loki`）|
| スキーマ | v13（TSDB） |
| ログ保持期間 | 72時間 |
| 認証 | 無効（開発環境） |

#### インデックスラベル

OTel Collector の `resource` processor により以下がラベルとして設定される：

- `service.name`
- `service.version`
- `deployment.environment`

---

### 3.5 Grafana

可視化・クエリの UI。

#### プロビジョニング（自動設定）

`config/grafana/provisioning/datasources/datasources.yaml` により、起動時に以下のデータソースを自動登録。

| データソース | URL | 用途 |
|---|---|---|
| Tempo | `http://tempo:3200` | トレース検索・Trace ID での絞り込み |
| Loki | `http://loki:3100` | ログ検索 |

#### Trace → Log 相関

Grafana の **Derived Fields** 機能により、Loki のログ内の `traceId` から Tempo の該当トレースへ直接ジャンプ可能。

---

## 4. ポート一覧

| サービス | ホストポート | コンテナポート | 用途 |
|---|---|---|---|
| springboot-app | 8080 | 8080 | HTTP API |
| otel-collector | 4317 | 4317 | OTLP gRPC |
| otel-collector | 4318 | 4318 | OTLP HTTP |
| otel-collector | 8888 | 8888 | Collector 自身のメトリクス |
| tempo | 3200 | 3200 | Tempo HTTP API |
| tempo | 4320 | 4317 | Tempo OTLP gRPC（ホスト側をずらして衝突回避） |
| loki | 3100 | 3100 | Loki HTTP API |
| grafana | 3000 | 3000 | Grafana Web UI |

---

## 5. セキュリティ考慮事項（開発環境）

本構成は開発・学習用途を想定しており、以下の設定は本番環境では変更が必要。

| 項目 | 現状（開発） | 本番推奨 |
|---|---|---|
| Grafana 認証 | admin/admin, 匿名閲覧可 | SSO/LDAP 連携、匿名無効化 |
| Loki 認証 | 無効 | 有効化 + TLS |
| OTel Collector TLS | 無効 | mTLS による相互認証 |
| トレースサンプリング | 1.0（全件） | 0.1〜0.3（本番負荷次第） |
| ストレージ | ローカルディスク | S3 / GCS / Azure Blob |

---

## 6. 起動手順

```bash
# 1. Spring Boot アプリのビルド
cd springboot-app
./gradlew bootJar
cd ..

# 2. Docker Compose で起動
docker compose up -d

# 3. 動作確認
curl http://localhost:8080/hello
curl http://localhost:8080/slow

# 4. Grafana でトレースを確認
open http://localhost:3000
# → Explore → Tempo → Search でトレースを検索
```

---

## 7. 今後の拡張ポイント

- **Prometheus 連携**: OTel Collector に `prometheus` exporter を追加し、Grafana でメトリクスダッシュボードを構築
- **Alerting**: Grafana Alert Rules で SLO 違反を Slack/PagerDuty へ通知
- **本番ストレージ**: Tempo / Loki のバックエンドを S3 互換ストレージに変更
- **マルチサービス**: 複数の Spring Boot サービス間のトレース伝播（W3C Trace Context）
