# TP gRPC – Boutique en microservices (Spring Boot 4.2)

Rendu du TP décrit dans [TP-gRPC-Spring-enonce-v1.1.md](TP-gRPC-Spring-enonce-v1.1.md).

Quatre projets Maven indépendants :

| Projet | Rôle | Port |
|---|---|---|
| `shop-proto` | contrats `.proto` compilés en jar (dépendance des 3 services) | – |
| `catalog-service` | référentiel produits | 9091 |
| `inventory-service` | stocks | 9092 |
| `order-service` | commandes, client de catalog et inventory | 9093 |

Stack : JDK 21, Maven 3.9, Spring Boot 4.2.0 avec le support gRPC intégré
(`spring-boot-starter-grpc-server` / `-client`, basé sur Spring gRPC), grpc-java 1.84, protobuf 4.36.
La démo du cours utilisait `net.devh` + Boot 3.5 ; ici je suis passé sur le support natif demandé
par l'énoncé (`@GrpcService` de `org.springframework.grpc`, `GrpcChannelFactory`, `@GlobalServerInterceptor`).

## Build

`shop-proto` doit être installé dans le dépôt Maven local avant les services :

```bash
cd shop-proto        && mvn install && cd ..
cd catalog-service   && mvn verify  && cd ..
cd inventory-service && mvn verify  && cd ..
cd order-service     && mvn verify  && cd ..
```

Après une modification d'un contrat, il suffit de refaire `mvn install` dans `shop-proto` : les services
dépendent de `shop-proto:1.0.0-SNAPSHOT` (version dans la propriété `shop-proto.version` de leur pom),
aucun fichier des services n'est à modifier ni à copier.

## Lancement

Dans trois terminaux :

```bash
java -jar catalog-service/target/catalog-service-1.0.0-SNAPSHOT.jar
java -jar inventory-service/target/inventory-service-1.0.0-SNAPSHOT.jar
java -jar order-service/target/order-service-1.0.0-SNAPSHOT.jar
```

(ou `mvn spring-boot:run` dans chaque dossier)

Configuration utile (surchargeable en ligne de commande `--propriete=valeur`) :

| Propriété | Service | Défaut |
|---|---|---|
| `spring.grpc.server.port` | tous | 9091 / 9092 / 9093 |
| `spring.grpc.client.channel.catalog.target` | order | `static://localhost:9091` |
| `spring.grpc.client.channel.inventory.target` | order | `static://localhost:9092` |
| `order.downstream-timeout` | order | `2s` |
| `catalog.simulated-latency` | catalog | `0s` |

## Contrats (`shop-proto`)

```
shop-proto/src/main/proto/shop/
├── common/v1/common.proto       Money, Error
├── catalog/v1/catalog.proto     CatalogService
├── inventory/v1/inventory.proto InventoryService
└── order/v1/order.proto         OrderService
```

Choix principaux :

- packages versionnés `shop.<domaine>.v1`, une requête / une réponse par RPC, enums préfixées avec une
  valeur `_UNSPECIFIED = 0` ;
- **montants** : `Money { currency_code, amount_minor }`, en centimes dans un `int64`. Pas de `double`
  (32,90 € = `3290`) ;
- les `.proto` sont aussi embarqués dans le jar, pour qu'un autre projet puisse les importer.

| Service | RPC | Type |
|---|---|---|
| CatalogService | `GetProduct` | unary |
| | `ListProducts` | server streaming |
| InventoryService | `GetStock`, `ReserveStock`, `ReleaseReservation` | unary |
| | `Restock` | client streaming |
| OrderService | `CreateOrder`, `GetOrder` | unary |
| | `PlaceOrders` | bidirectional streaming |

`ReleaseReservation` n'est pas dans l'énoncé : je l'ai ajouté pour pouvoir annuler les réservations
déjà faites quand une ligne d'une commande échoue (voir plus bas).

## Points de conception

**Traces des appels (catalog, et aussi les deux autres)** : un `ServerInterceptor` global
(`CallLoggingInterceptor`) log `méthode -> code (durée)` à la fermeture de l'appel, ou `CANCELLED` si le
client part avant. Le code métier n'est pas modifié.

```
INFO  CallLoggingInterceptor : shop.catalog.v1.CatalogService/GetProduct -> OK (1 ms)
WARN  CallLoggingInterceptor : shop.catalog.v1.CatalogService/GetProduct -> NOT_FOUND (0 ms) Produit inconnu : NOPE-404
```

**Stock jamais négatif** : toutes les opérations lecture + écriture de `StockStore` sont `synchronized`
sur le même objet. Testé avec 50 réservations simultanées sur BOOK-002 (3 en stock) : 3 OK, 47
`FAILED_PRECONDITION`, stock final 0.

**Réapprovisionnement** : les lignes reçues sont gardées en mémoire et appliquées d'un coup à la fin du
flux. Une ligne invalide renvoie `INVALID_ARGUMENT` et rien n'est appliqué ; si le client coupe le flux,
rien n'est appliqué non plus.

**Commande tout ou rien** :
1. validation de la requête (`INVALID_ARGUMENT`, source `order-service`) ;
2. vérification de *tous* les produits auprès du catalogue avant de réserver quoi que ce soit ;
3. calcul des montants ;
4. réservation ligne par ligne ; au premier échec, les lignes déjà réservées sont annulées
   (`ReleaseReservation`) puis l'erreur est renvoyée.

**Erreurs d'un autre service** : le code d'origine est conservé, et le service en cause est indiqué
dans la description (`[catalog-service] Produit inconnu : ZZZ-999`) et dans le trailer
`x-error-source`. Dans le flux `PlaceOrders`, l'erreur est renvoyée dans le message
(`Error { code, message, source }`) pour ne pas couper le flux.

**Deadline** : chaque appel vers catalog ou inventory a une deadline de `order.downstream-timeout` (2 s).
Piège rencontré pendant la recette : juste après le redémarrage du catalogue (scénario 10 → 11), le canal
gRPC de order-service est encore en backoff de reconnexion et le premier appel échoue immédiatement en
`UNAVAILABLE` au lieu d'attendre. Sur `UNAVAILABLE`, order-service force donc la reconnexion
(`resetConnectBackoff`) et rejoue **une fois** les appels idempotents (`GetProduct`,
`ReleaseReservation`), avec la **même** deadline : on n'attend jamais plus de 2 s au total.
`ReserveStock` n'est jamais rejoué (risque de double réservation).

**Pas de `orElseThrow()` dans les services gRPC** : une exception non gérée arrive en `UNKNOWN` côté
client ; toutes les erreurs passent par `onError(Status...)`, et une erreur inattendue dans order-service
devient `INTERNAL`.

## Tests

`mvn verify` dans chaque service. Ce sont des `@SpringBootTest` avec `@AutoConfigureTestGrpcTransport` :
le vrai serveur gRPC démarre mais en transport *in-process* (port `-1` dans les logs), aucun port réseau
n'est ouvert.

Pour order-service, catalog et inventory sont remplacés par de faux services (`FakeCatalogService`,
`FakeInventoryService`) déclarés comme beans de test : ils sont servis par le même serveur in-process, et
les canaux `catalog` / `inventory` y sont redirigés par le transport de test. On peut ainsi simuler un
catalogue lent, indisponible, un inventaire qui tombe au milieu d'une commande...

| Projet | Tests |
|---|---|
| catalog-service | 9 (produit, NOT_FOUND, INVALID_ARGUMENT, filtres, logs, latence) |
| inventory-service | 16 (stock, réservation, annulation, réappro, concurrence) |
| order-service | 15 (commande, relecture, validations, erreurs distantes, tout-ou-rien, deadline, lot) |

## Recette avec grpcurl

Les services exposent la réflexion gRPC : grpcurl n'a pas besoin des `.proto`.
Commandes en bash (sous PowerShell, remplacer les heredocs par un fichier `-d @ < fichier.json`).

```bash
# 1. Services exposés
grpcurl -plaintext localhost:9091 list
grpcurl -plaintext localhost:9092 list
grpcurl -plaintext localhost:9093 list
grpcurl -plaintext localhost:9093 describe shop.order.v1.OrderService

# 2. Lister les livres -> 2 produits
grpcurl -plaintext -d '{"category":"CATEGORY_BOOK"}' localhost:9091 shop.catalog.v1.CatalogService/ListProducts

# 3. Réapprovisionnement en un seul appel -> 3 lignes, 15 unités, ELEC-002 = 8, NEW-001 = 7
grpcurl -plaintext -d @ localhost:9092 shop.inventory.v1.InventoryService/Restock <<EOF
{"sku":"ELEC-002","quantity":5}
{"sku":"ELEC-002","quantity":3}
{"sku":"NEW-001","quantity":7}
EOF

# 4. Commande 2 x BOOK-001 + 1 x ELEC-001 -> total 15570 centimes (155,70 €)
grpcurl -plaintext -d '{"customer_id":"client-42","items":[{"sku":"BOOK-001","quantity":2},{"sku":"ELEC-001","quantity":1}]}' \
  localhost:9093 shop.order.v1.OrderService/CreateOrder
grpcurl -plaintext -d '{"sku":"BOOK-001"}' localhost:9092 shop.inventory.v1.InventoryService/GetStock   # 8

# 5. Relire la commande (id renvoyé au 4)
grpcurl -plaintext -d '{"order_id":"<id>"}' localhost:9093 shop.order.v1.OrderService/GetOrder

# 6. Référence inconnue -> NOT_FOUND, "[catalog-service] Produit inconnu : ZZZ-999"
grpcurl -plaintext -d '{"customer_id":"c1","items":[{"sku":"ZZZ-999","quantity":1}]}' \
  localhost:9093 shop.order.v1.OrderService/CreateOrder

# 7. 1 x BOOK-001 + 5 x BOOK-002 -> FAILED_PRECONDITION, BOOK-001 toujours à 8
grpcurl -plaintext -d '{"customer_id":"c1","items":[{"sku":"BOOK-001","quantity":1},{"sku":"BOOK-002","quantity":5}]}' \
  localhost:9093 shop.order.v1.OrderService/CreateOrder
grpcurl -plaintext -d '{"sku":"BOOK-001"}' localhost:9092 shop.inventory.v1.InventoryService/GetStock

# 8. Commande sans ligne -> INVALID_ARGUMENT
grpcurl -plaintext -d '{"customer_id":"c1"}' localhost:9093 shop.order.v1.OrderService/CreateOrder

# 9. Lot : valide, invalide, valide -> 3 résultats dans l'ordre (order, error, order)
grpcurl -plaintext -d @ localhost:9093 shop.order.v1.OrderService/PlaceOrders <<EOF
{"correlation_id":"A","order":{"customer_id":"c1","items":[{"sku":"CLOT-001","quantity":1}]}}
{"correlation_id":"B","order":{"customer_id":"c1"}}
{"correlation_id":"C","order":{"customer_id":"c1","items":[{"sku":"ELEC-002","quantity":1}]}}
EOF

# 10. Arrêter catalog-service (Ctrl+C) puis commander -> UNAVAILABLE
grpcurl -plaintext -d '{"customer_id":"c1","items":[{"sku":"BOOK-001","quantity":1}]}' \
  localhost:9093 shop.order.v1.OrderService/CreateOrder

# 11. Relancer le catalogue en le ralentissant, puis commander -> DEADLINE_EXCEEDED après ~2 s
java -jar catalog-service/target/catalog-service-1.0.0-SNAPSHOT.jar --catalog.simulated-latency=3s
time grpcurl -plaintext -d '{"customer_id":"c1","items":[{"sku":"BOOK-001","quantity":1}]}' \
  localhost:9093 shop.order.v1.OrderService/CreateOrder
```

Résultats obtenus sur ma machine (les 3 services démarrés à l'état initial, scénarios enchaînés) :

| # | Résultat |
|---|---|
| 1 | chaque service liste son service métier + `grpc.reflection.v1.ServerReflection` + `grpc.health.v1.Health` |
| 2 | BOOK-001, BOOK-002 |
| 3 | `line_count: 3`, `total_units: 15`, ELEC-002 = 8, NEW-001 = 7 |
| 4 | total 15570 EUR, stock BOOK-001 = 8 |
| 5 | commande identique |
| 6 | `NOT_FOUND [catalog-service] Produit inconnu : ZZZ-999` |
| 7 | `FAILED_PRECONDITION [inventory-service] Stock insuffisant pour BOOK-002 : 5 demande(s), 3 disponible(s)`, BOOK-001 = 8 |
| 8 | `INVALID_ARGUMENT [order-service] La commande doit contenir au moins une ligne` |
| 9 | A → order, B → error INVALID_ARGUMENT, C → order |
| 10 | `UNAVAILABLE [catalog-service] service injoignable` (~0,2 s) |
| 11 | `DEADLINE_EXCEEDED [catalog-service] pas de reponse dans le delai imparti` (~2,0 s) |

## Limites connues

- Données en mémoire : tout est perdu au redémarrage d'un service.
- Si une réservation part mais que la réponse se perd (deadline dépassée côté order alors que
  inventory a bien réservé), la réservation reste orpheline. Il faudrait une clé d'idempotence
  (ex. id de commande) dans `ReserveStockRequest`, ou une expiration des réservations non confirmées.
- Pas de TLS ni d'authentification (hors périmètre du TP).
