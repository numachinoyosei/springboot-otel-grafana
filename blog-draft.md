# Spring Boot × OpenTelemetry × Tempo × Grafana で始める分散トレーシング入門

## はじめに

マイクロサービスが普及した現代では、「あのエラーはどのサービスで起きたのか？」「このAPIがなぜ遅いのか？」といった問いに素早く答える力が不可欠になっています。

その鍵を握るのが **分散トレーシング（Distributed Tracing）** です。

本記事では、Spring Boot アプリケーションに OpenTelemetry を導入し、OTel Collector → Grafana Tempo → Grafana というスタックでトレースを可視化するまでの手順を、**すべて Docker Compose で動かしながら** 解説します。

---

## オブザーバビリティとは何か？

### 「監視」と「オブザーバビリティ」はどう違うのか

「監視（Monitoring）」は耳慣れた言葉です。サーバーの CPU が 90% を超えたらアラートを鳴らす、HTTP のエラーレートが一定を超えたらページャーを叩く——これは従来型の監視です。

しかしこのアプローチには根本的な限界があります。**「何かがおかしいことはわかるが、なぜおかしいのかはわからない」** という点です。

**オブザーバビリティ（Observability）** はその先を目指します。制御理論から借用した概念で、「システムの外部出力だけを見て、内部状態を推測できる性質」のことです。ソフトウェアの文脈では、「本番で起きた未知の障害を、事前に計装しておいたデータだけで原因まで掘り下げられるか」という問いに答える力です。

```
監視 (Monitoring)
  → 「何かがおかしい」を知る ──── アラート
オブザーバビリティ (Observability)
  → 「なぜおかしいのか」を知る ── 原因究明・再発防止
```

### オブザーバビリティを支える 3 本柱

オブザーバビリティは以下の 3 種類のテレメトリデータで構成されます。それぞれの役割を理解することが第一歩です。

#### 1. ログ（Logs）— 「何が起きたか」の記録

```
2026-03-31 12:00:01 [http-nio-8080-exec-1] ERROR ProductService - DB connection failed
```

最も馴染み深いデータです。アプリケーションがその時点で起こしたイベントを時系列で記録します。

- **強み**: 詳細な文脈情報を持てる。人間が読める
- **弱み**: 量が多く、単体では「このリクエストに関連するログはどれか」を特定しにくい

#### 2. メトリクス（Metrics）— 「どれくらいか」の数値

```
http_requests_total{method="GET", status="200"} 4201
http_request_duration_seconds_bucket{le="0.1"} 3987
```

時系列の集計値です。グラフにして傾向を把握するのに向いています。

- **強み**: 軽量でリアルタイムに近い。ダッシュボードでのトレンド監視に最適
- **弱み**: 集計してしまうため、「特定のリクエストで何が起きたか」は追えない

#### 3. トレース（Traces）— 「どこを通ったか」の軌跡

```
[HTTP GET /api/products]  324ms
  ├── [Controller#findAll]  320ms
  │     ├── [SELECT * FROM products]  8ms
  │     └── [SELECT sleep_ms(1500)]  1502ms  ← ここが遅い！
  └── [JSON Serialization]  4ms
```

1 回のリクエストが複数のサービスやコンポーネントをどう渡り歩いたかを可視化します。「スパン」と呼ばれる処理の断片を木構造で繋いだものがトレースです。

- **強み**: どこで時間がかかっているか・どのコンポーネントでエラーが起きたかが一目瞭然
- **弱み**: ストレージコストが高く、全リクエストを記録するのは現実的でない（サンプリングが必要）

---

## なぜオブザーバビリティが重要なのか

### ① マイクロサービス時代の「犯人探し」

モノリスの時代はアプリケーションが 1 つだったため、ログを `grep` すれば原因に辿り着けました。マイクロサービスでは、1 回のユーザー操作がサービス A → B → C → D と連鎖します。

```
ユーザー「カートに入らない」
  → フロントエンド、APIゲートウェイ、商品サービス、在庫サービス、決済サービス…
  → どこで何が起きた？
```

各サービスのログを別々に眺めていては、原因特定に数時間かかることもあります。トレースがあれば、リクエストの「足跡」をひとつのビューで追えます。

### ② 「再現できない遅さ」への対処

「昨日の夜だけ遅かった」「特定のユーザーだけ遅い」というバグは、ローカルでは再現できません。オブザーバビリティがなければ、原因不明のまま「とりあえず様子見」になりがちです。

オブザーバビリティがあれば、**その遅かったリクエストのトレース** を事後に参照し、どのクエリで何ミリ秒かかったかを正確に把握できます。

### ③ MTTR（平均復旧時間）の短縮

障害対応のコストの多くは「原因特定」に費やされます。オブザーバビリティが整備されたチームでは、アラートが鳴った瞬間にトレースを開き、5 分以内に原因コンポーネントを特定できます。

---

## オブザーバビリティで「できること」が変わる

| 状況 | オブザーバビリティなし | オブザーバビリティあり |
|------|----------------------|----------------------|
| APIが遅い | 「どこが遅いかわからない」でログを全文検索 | トレースで遅いスパンを即特定 |
| エラーの原因 | ログをひとつひとつ追って状況を再構築 | エラースパンのスタックトレース＋関連ログを一画面で確認 |
| DBスロークエリ | 定期的にスロークエリログをチェック | トレース上の DB スパンが長い箇所をリアルタイムに発見 |
| サービス間の依存 | 設計書やコードリーディングで推測 | サービスマップで実際の通信フローを可視化 |
| 新機能のパフォーマンス | リリース後に気づく | リリース直後にトレースで P99 レイテンシを確認 |

### 具体例：DB スロークエリをトレースで発見する

本記事で構築するシステムでは、以下の 3 種類のリクエストをブラウザのボタンから発火できます。

- **通常リクエスト**: `SELECT * FROM products` が数ミリ秒で完了
- **スロークエリ**: `SELECT sleep_ms(1500)` を含み 1.5 秒以上かかる
- **エラー**: ゼロ除算 `1/0` で DB エラーが発生

Grafana Tempo でそれぞれのトレースを開くと、スロークエリのトレースでは DB スパンだけが極端に長く表示されます。「遅い理由はこの SQL だ」と**コードを読まずに** 特定できるのがトレーシングの威力です。

---

## OpenTelemetry が解決する問題

### バックエンドに縛られない計装

オブザーバビリティの重要性が認識されるにつれ、Zipkin・Jaeger・Datadog・New Relic など様々なバックエンドが登場しました。しかし各ツールが独自の SDK を持つため、「Zipkin から Jaeger に移行したい」となると **アプリのコードを全部書き直し** が必要でした。

```
【以前】
アプリ ──Zipkin SDK──→ Zipkin
  ↑ バックエンドを変えると SDK 変更が必要

【OpenTelemetry 以降】
アプリ ──OTel SDK──→ OTel Collector ──→ Tempo / Jaeger / Datadog / ...
  ↑ アプリは変えずに設定ファイルだけ変更
```

**OpenTelemetry（OTel）** は CNCF（Cloud Native Computing Foundation）が標準化を進めているオープンソースプロジェクトで、テレメトリデータの収集・エクスポートを**ベンダー非依存**で行うための API・SDK・プロトコルを定めています。

### Spring Boot との親和性

Spring Boot 3.x は Micrometer Tracing を通じて OTel を公式サポートしています。設定ファイルに数行追加するだけで、以下が**自動計装**されます。

- HTTP リクエスト / レスポンスのスパン
- JDBC クエリのスパン
- `@Async` / スケジュールタスクのスパン
- ログへの Trace ID / Span ID の自動埋め込み

アプリのビジネスロジックには一切手を加えずに、本格的なオブザーバビリティを導入できます。

---

---

## 対象読者

- Spring Boot でバックエンド開発をしている方
- ログを眺めるだけのデバッグに限界を感じている方
- Grafana Tempo や OpenTelemetry に興味はあるが、何から始めればいいか分からない方

---

## 使用するバージョン

| ツール | バージョン |
|---|---|
| Spring Boot | 3.4.4 |
| Java | 21 |
| OTel Collector Contrib | 0.145.0 |
| Grafana Tempo | 2.10.10 |
| Grafana Loki | 3.6.7 |
| Grafana | 11.6.0 |

---

## アーキテクチャ全体像

まず、今回構築するシステムの全体図を示します。

```
Spring Boot App
  │
  │ OTLP/gRPC (traces + logs)
  ▼
OTel Collector  ←── すべてのテレメトリの玄関口
  │                  受信・加工・ルーティング
  ├── OTLP/gRPC ──▶ Grafana Tempo  (トレース保存)
  │
  └── HTTP Push ──▶ Grafana Loki   (ログ保存)
                          │
                    両方のデータを
                          │
                          ▼
                    Grafana (可視化)
```

**ポイント**: OTel Collector をハブにすることで、Spring Boot 側は「Collector に投げるだけ」で済み、バックエンドの変更が Spring Boot に影響しません。

---

## なぜ OpenTelemetry なのか？

OpenTelemetry (OTel) は、テレメトリデータ（トレース・メトリクス・ログ）の収集・エクスポートを標準化したオープンソースプロジェクトです。

**従来の問題点**: Zipkin を使っていたら Zipkin の SDK、Jaeger を使っていたら Jaeger の SDK、というようにバックエンド依存のコードになりがちでした。

**OTel の解決策**: ベンダーニュートラルな API/SDK を使い、エクスポート先は設定だけで切り替えられます。アプリのコードは変えずにバックエンドを Zipkin → Tempo に移行するのも容易です。

---

## ステップ 1: ディレクトリ構成

```
.
├── docker-compose.yml
├── config/
│   ├── otel-collector-config.yaml
│   ├── tempo.yaml
│   ├── loki-config.yaml
│   └── grafana/
│       └── provisioning/
│           └── datasources/
│               └── datasources.yaml
└── springboot-app/
    ├── Dockerfile
    ├── pom.xml          ← Maven を使用
    └── src/
        └── main/
            ├── java/com/example/demo/
            │   ├── ProductController.java
            │   ├── ProductService.java
            │   ├── ProductRepository.java
            │   └── Product.java
            └── resources/
                ├── application.properties
                └── static/
                    └── index.html   ← デモ UI
```

---

## ステップ 2: Spring Boot の設定

### 依存ライブラリ（pom.xml）

今回は Maven を使います。BOM（Bill of Materials）で OTel 系ライブラリのバージョンを一元管理します。

```xml
<parent>
  <groupId>org.springframework.boot</groupId>
  <artifactId>spring-boot-starter-parent</artifactId>
  <version>3.4.4</version>
</parent>

<dependencyManagement>
  <dependencies>
    <!-- OTel BOM でバージョンを一元管理 -->
    <dependency>
      <groupId>io.opentelemetry.instrumentation</groupId>
      <artifactId>opentelemetry-instrumentation-bom</artifactId>
      <version>2.14.0</version>
      <type>pom</type>
      <scope>import</scope>
    </dependency>
  </dependencies>
</dependencyManagement>

<dependencies>
  <dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-web</artifactId>
  </dependency>
  <dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-actuator</artifactId>
  </dependency>
  <dependency>
    <groupId>org.springframework.boot</groupId>
    <artifactId>spring-boot-starter-data-jpa</artifactId>
  </dependency>

  <!-- Micrometer Tracing の OTel ブリッジ -->
  <dependency>
    <groupId>io.micrometer</groupId>
    <artifactId>micrometer-tracing-bridge-otel</artifactId>
  </dependency>

  <!-- OTLP 形式でエクスポート -->
  <dependency>
    <groupId>io.opentelemetry</groupId>
    <artifactId>opentelemetry-exporter-otlp</artifactId>
  </dependency>

  <!-- H2 インメモリ DB（スロークエリのデモ用） -->
  <dependency>
    <groupId>com.h2database</groupId>
    <artifactId>h2</artifactId>
    <scope>runtime</scope>
  </dependency>
</dependencies>
```

### application.properties

```properties
spring.application.name=springboot-app

# H2 インメモリ DB
spring.datasource.url=jdbc:h2:mem:testdb;DB_CLOSE_DELAY=-1
spring.datasource.driver-class-name=org.h2.Driver
spring.jpa.database-platform=org.hibernate.dialect.H2Dialect
spring.jpa.hibernate.ddl-auto=create-drop

# 開発環境: 全リクエストをサンプリング（本番では 0.1 程度に下げること）
management.tracing.sampling.probability=1.0

# OTel Collector への送信先
management.otlp.tracing.endpoint=http://otel-collector:4318/v1/traces
management.otlp.logging.endpoint=http://otel-collector:4318/v1/logs

# Hibernate スロークエリログ: 100ms 以上かかったクエリを WARN 出力
spring.jpa.properties.hibernate.session.events.log.LOG_QUERIES_SLOWER_THAN_MS=100

# ログパターン: traceId/spanId を自動埋め込み
logging.pattern.console=%d{yyyy-MM-dd HH:mm:ss} [%thread] %-5level [%X{traceId},%X{spanId}] %logger{36} - %msg%n
```

**ポイント①**: `management.tracing.sampling.probability=1.0` は全リクエストをトレースします。本番では `0.1`（10%）程度に下げましょう。

**ポイント②**: `LOG_QUERIES_SLOWER_THAN_MS=100` で Hibernate が 100ms 超のクエリを自動的に WARN ログに記録します。ログには Trace ID も含まれるため、トレースと突き合わせて調査できます。

**ポイント③**: ログパターンの `[%X{traceId},%X{spanId}]` が後で Grafana 上でログとトレースを行き来する基盤になります。

### コントローラーとサービス（スロークエリ デモ）

今回は 3 種類の通信を発生させるエンドポイントを用意します。

```java
// ProductController.java
@RestController
@RequestMapping("/api/products")
public class ProductController {

    private final ProductService productService;

    @GetMapping
    public List<Product> findAll() {
        return productService.findAll();                 // 通常クエリ（数ms）
    }

    @GetMapping("/slow")
    public List<Product> findAllSlow() {
        return productService.findAllSlow();             // スロークエリ（1500ms）
    }

    @GetMapping("/error")
    public List<Product> findAllWithError() {
        return productService.findAllWithError();        // ゼロ除算エラー
    }
}
```

```java
// ProductService.java — スロークエリの実装
public List<Product> findAllSlow() {
    log.warn("findAllSlow: start (sleep 1500ms + findAll)");
    // ① JdbcTemplate で sleep_ms(1500) を 1 回だけ実行 → 必ず 1500ms かかる
    jdbcTemplate.queryForObject("SELECT sleep_ms(1500)", Integer.class);
    // ② 通常の JPA クエリ
    return productRepository.findAll();
}
```

> **なぜ `sleep_ms` を 1 回だけ呼ぶのか？**
> `WHERE sleep_ms(1500) = 0` を WHERE 句に書くと、行数分だけ実行され
> 5 行 × 1500ms = 7500ms になってしまいます。
> `JdbcTemplate` で独立した 1 クエリとして実行することで、行数によらず確実に 1500ms になります。

---

## ステップ 3: OTel Collector の設定

OTel Collector は「受信 → 加工 → 送信」の 3 段階パイプラインで動きます。

```yaml
# config/otel-collector-config.yaml
receivers:
  otlp:
    protocols:
      grpc:
        endpoint: 0.0.0.0:4317
      http:
        endpoint: 0.0.0.0:4318

processors:
  memory_limiter:
    limit_mib: 512
    spike_limit_mib: 128
  batch:
    timeout: 1s
    send_batch_size: 1024
  resource:
    attributes:
      - action: insert
        key: loki.resource.labels
        value: service.name, service.version, deployment.environment

exporters:
  otlp/tempo:
    endpoint: tempo:4317
    tls:
      insecure: true
  loki:
    endpoint: http://loki:3100/loki/api/v1/push

service:
  pipelines:
    traces:
      receivers: [otlp]
      processors: [memory_limiter, batch]
      exporters: [otlp/tempo]
    logs:
      receivers: [otlp]
      processors: [memory_limiter, resource, batch]
      exporters: [loki]
```

**パイプラインが 2 本あることに注目**:
- `traces` パイプライン: Spring Boot のトレース → Tempo へ
- `logs` パイプライン: Spring Boot のログ → Loki へ

`resource` processor は Loki のインデックスラベルを定義しています。これにより `{service_name="springboot-app"}` でログを絞り込めるようになります。

---

## ステップ 4: Grafana Tempo の設定

```yaml
# config/tempo.yaml
server:
  http_listen_port: 3200

distributor:
  receivers:
    otlp:
      protocols:
        grpc:
          endpoint: 0.0.0.0:4317

storage:
  trace:
    backend: local
    wal:
      path: /tmp/tempo/wal
    local:
      path: /tmp/tempo/blocks

compactor:
  compaction:
    block_retention: 24h

overrides:
  defaults:
    metrics_generator:
      processors: [service-graphs, span-metrics]
```

`metrics_generator` の `service-graphs` を有効にすると、トレースデータから**サービスマップ**（サービス間の依存関係グラフ）が自動生成されます。複数サービスに展開したときに非常に便利な機能です。

---

## ステップ 5: Grafana Datasource の自動プロビジョニング

Grafana は設定ファイルをマウントするだけで、起動時にデータソースを自動登録できます。

```yaml
# config/grafana/provisioning/datasources/datasources.yaml
apiVersion: 1

datasources:
  - name: Tempo
    type: tempo
    url: http://tempo:3200
    isDefault: true
    uid: tempo
    jsonData:
      tracesToLogsV2:
        datasourceUid: loki   # ← Trace → Log へのリンク設定
        tags:
          - key: service.name
            value: service_name

  - name: Loki
    type: loki
    url: http://loki:3100
    uid: loki
    jsonData:
      derivedFields:
        - datasourceUid: tempo
          matcherRegex: '"traceId":"(\w+)"'   # ← Log → Trace へのリンク設定
          name: TraceID
          url: '${__value.raw}'
```

この設定により Grafana 上で **ログ ↔ トレースを相互に行き来** できるようになります。

---

## ステップ 6: docker-compose.yml

```yaml
version: '3.8'

networks:
  observability:
    driver: bridge

services:
  springboot-app:
    build: ./springboot-app
    ports:
      - "8080:8080"
    environment:
      - OTEL_SERVICE_NAME=springboot-app
      - OTEL_EXPORTER_OTLP_ENDPOINT=http://otel-collector:4317
      - OTEL_EXPORTER_OTLP_PROTOCOL=grpc
    networks:
      - observability

  otel-collector:
    image: otel/opentelemetry-collector-contrib:0.145.0
    ports:
      - "4317:4317"
      - "4318:4318"
    volumes:
      - ./config/otel-collector-config.yaml:/etc/otelcol-contrib/config.yaml:ro
    networks:
      - observability

  tempo:
    image: grafana/tempo:2.10.10
    ports:
      - "3200:3200"
    volumes:
      - ./config/tempo.yaml:/etc/tempo/tempo.yaml:ro
    command: ["-config.file=/etc/tempo/tempo.yaml"]
    networks:
      - observability

  loki:
    image: grafana/loki:3.6.7
    ports:
      - "3100:3100"
    volumes:
      - ./config/loki-config.yaml:/etc/loki/loki-config.yaml:ro
    command: ["-config.file=/etc/loki/loki-config.yaml"]
    networks:
      - observability

  grafana:
    image: grafana/grafana:11.6.0
    ports:
      - "3000:3000"
    environment:
      - GF_SECURITY_ADMIN_USER=admin
      - GF_SECURITY_ADMIN_PASSWORD=admin
    volumes:
      - ./config/grafana/provisioning:/etc/grafana/provisioning:ro
    networks:
      - observability
```

---

## ステップ 7: 起動して確認する

```bash
# 全サービスをビルドして起動（初回は Maven ビルドも走るため数分かかります）
docker compose up -d --build

# 動作確認（起動に 30 秒ほどかかります）
curl http://localhost:8080/actuator/health     # {"status":"UP"}

# 3 種類のリクエストを送る
curl http://localhost:8080/api/products        # 通常クエリ（数ms）
curl http://localhost:8080/api/products/slow   # スロークエリ（約 1.5 秒）
curl http://localhost:8080/api/products/error  # エラー（500 レスポンス）
```

### Grafana でトレースを確認する

1. `http://localhost:3000` にアクセス（admin/admin）
2. 左メニューの **Explore** を開く
3. データソースとして **Tempo** を選択
4. **Search** タブで `service.name = springboot-app` を指定して Run Query
5. レスポンスタイムが長い `/api/products/slow` のトレースをクリック

トレース詳細画面では、HTTP リクエストの各スパン（処理の断片）が階層的に表示されます。`SELECT sleep_ms(1500)` のスパンが突出して長いことが一目でわかります。

### ログと紐づける

トレース詳細画面から **Loki** のログへジャンプできます。

1. スパンをクリック
2. **Logs for this span** リンクをクリック
3. そのリクエストに関連するログだけが Loki で表示される

これがトレースとログの **相関（Correlation）** です。

---

## 詰まりやすいポイント

### Q. Spring Boot が OTel Collector に接続できない

`OTEL_EXPORTER_OTLP_ENDPOINT` の値が `http://otel-collector:4317` になっているか確認してください。Docker 外（ローカル実行）の場合は `http://localhost:4317` です。

### Q. Grafana にトレースが表示されない

OTel Collector のログを確認します：

```bash
docker compose logs otel-collector
```

`"Everything is ready. Begin running and processing data."` が出ていれば起動成功です。トレースが届いていれば `"Traces exporter" sent spans` のようなログが出ます。

### Q. Loki にログが届かない

`resource` processor の `loki.resource.labels` で指定したラベルが Loki の schema に合っているか確認してください。ラベル名にドット（`.`）が含まれる場合、Loki 側でアンダースコアに変換されます（`service.name` → `service_name`）。

---

## まとめ

本記事では、Spring Boot + OpenTelemetry + Tempo + Grafana のスタックで分散トレーシング基盤を構築しました。

| やったこと | ポイント |
|---|---|
| Spring Boot の計装 | Micrometer Tracing + OTel bridge で最小コード変更 |
| OTel Collector | トレースとログを一元受信し、適切なバックエンドへルーティング |
| Grafana Tempo | 高パフォーマンスなトレースストレージ |
| Grafana Loki | ログをトレース ID で紐づけ可能に |
| Grafana | トレース ↔ ログを相互リンクする可視化 |

**次のステップ**として、以下の拡張を検討してみてください：

- **Prometheus 連携**: メトリクスも OTel Collector 経由で収集し、Grafana で RED メトリクス（Rate/Errors/Duration）ダッシュボードを構築する
- **本番ストレージ**: Tempo と Loki のバックエンドをローカルディスクから S3 互換ストレージに変更する
- **複数サービス**: サービス B を追加し、サービス間をまたぐトレース（Trace Context Propagation）を体験する

---

## 参考資料

- [OpenTelemetry 公式ドキュメント](https://opentelemetry.io/docs/)
- [Grafana Tempo 公式ドキュメント](https://grafana.com/docs/tempo/latest/)
- [Spring Boot Actuator - Tracing](https://docs.spring.io/spring-boot/docs/current/reference/html/actuator.html#actuator.micrometer-tracing)
- [OpenTelemetry Collector ドキュメント](https://opentelemetry.io/docs/collector/)
