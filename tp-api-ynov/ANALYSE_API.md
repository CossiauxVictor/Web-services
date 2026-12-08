# TP API Ynov – Analyse et correction du problème

7 décembre 2026

## Contexte

Le TP fournit une API REST de catalogue de produits (projet `tp-api-ynov`). Elle « marche » au sens où elle démarre et répond, mais elle ne respecte pas les règles d'une API REST propre et elle a plusieurs failles. Mon objectif : comprendre le code, lister les problèmes, les corriger, et expliquer chaque choix.

**Stack technique**

| Élément | Valeur |
| --- | --- |
| Framework | Spring Boot 3.5.16 (web + data-jpa) |
| Java | 17 (cible du `pom.xml`) |
| Base de données | H2 en mémoire, recréée à chaque démarrage |
| Port | 8088 |
| Données de départ | 5 produits insérés au démarrage par un `CommandLineRunner` |

**Organisation du code (avant correction)**

- `model/Produit.java` : l'entité JPA (nom, référence, prix, prix d'achat, stock, catégorie, date, statut).
- `repository/ProduitRepository.java` : un `JpaRepository` vide.
- `service/ProduitService.java` : la logique métier (lister, trouver, créer, modifier, chercher).
- `controller/ProduitController.java` : les 8 routes exposées.
- `application.properties` : la configuration.

## Démarche

J'ai suivi la même méthode que pour un audit de code : d'abord lire, ensuite prouver, enfin corriger.

1. **Lire tous les fichiers** dans l'ordre des couches : config → modèle → repository → service → contrôleur. Ça permet de comprendre ce que chaque couche est censée faire avant de juger le code.
2. **Lancer l'API d'origine** (`mvn package` puis `java -jar`) et appeler chaque route avec `curl`. Je ne voulais pas me contenter de « je pense que c'est un bug » : chaque problème du tableau suivant a été reproduit avec une vraie requête.
3. **Classer les problèmes par gravité** : d'abord la sécurité (fuite d'informations), ensuite ce qui casse les données (stock négatif, écrasement de produit), puis le respect des conventions REST, et enfin la qualité du code.
4. **Corriger** en gardant le même périmètre fonctionnel (mêmes données, mêmes fonctionnalités), pour que la comparaison avant/après soit claire.
5. **Vérifier** : relancer l'API corrigée et rejouer les mêmes requêtes, plus des tests automatiques.

## Problèmes trouvés

Le problème principal : l'API répond **200 OK à tout**, même quand ça plante, et elle laisse le client faire n'importe quoi sur les données. J'ai trouvé 14 problèmes, tous reproduits avec `curl` sur l'API d'origine.

### 1. Sécurité

| # | Où | Problème | Preuve (requête → réponse) |
| --- | --- | --- | --- |
| 1 | `GET /api/tout` | Expose la config interne : URL de la base, utilisateur `sa`, version de Java. Un attaquant sait exactement quoi viser. | `"configuration":{"baseDeDonnees":"jdbc:h2:mem:catalogue","versionJava":"25.0.1","utilisateurTechnique":"sa"}` |
| 2 | `application.properties` | `include-stacktrace=always` et `include-exception=true` : chaque erreur 500 renvoie la pile d'appels Java complète (noms de classes, numéros de ligne). | `decrementerStock?id=999` → `"trace":"java.util.NoSuchElementException ... ProduitController.java:74"` |
| 3 | `GET /api/getProduitById` | Le `catch` renvoie `e.toString()` au client : encore une fuite de détail technique. | `id=999` → `"java.util.NoSuchElementException: No value present"` |
| 4 | Entité `Produit` renvoyée telle quelle | Le `prixAchat` (prix fournisseur, donc la marge) est visible par n'importe quel client du catalogue. | Visible dans toutes les réponses |
| 5 | `POST /api/createProduit` | **Mass assignment** : le client peut envoyer un `id`. JPA fait alors un `merge` et **écrase le produit existant**. | `{"id":2,"nomProduit":"PIRATE","prix_unitaire":-5}` → la souris (id 2) devient « PIRATE » à -5 € |

### 2. Intégrité des données

| # | Où | Problème | Preuve |
| --- | --- | --- | --- |
| 6 | `decrementerStock` | Aucun contrôle : le stock peut devenir négatif. | Écran 34" (stock 4), `qte=10` → `"stock_restant":-6` |
| 7 | `decrementerStock` | Une quantité négative **augmente** le stock. | `qte=-1000` → `"stock_restant":1050` |
| 8 | `decrementerStock` | Lire / modifier / sauver sans transaction ni verrou : deux commandes simultanées peuvent perdre une mise à jour. | Repéré à la lecture du code |
| 9 | `POST /api/updateProduit` | Remplace tout l'objet : un champ absent du JSON est remis à `null`/`0`. Sans `id`, ça **crée** un produit au lieu de modifier. | `{"id":3,"stock":5}` → l'écran 27" perd nom, prix et référence |
| 10 | `createProduit` | Aucune validation : nom vide, prix négatif, référence en double acceptés. | `{}` → produit créé avec tout à `null` |

### 3. Non-respect de REST / HTTP

| # | Où | Problème |
| --- | --- | --- |
| 11 | Toutes les routes | Des **verbes dans les URL** (`getAllProduits`, `createProduit`, `deleteProduit`...) au lieu d'une ressource `/produits` + méthode HTTP. Casse incohérente (`/api/Produit/...`). Pas de version (`/v1`). |
| 12 | `deleteProduit`, `decrementerStock` | **GET qui modifie des données**. Un GET doit être sûr : un robot, un préchargement de lien ou un cache peut supprimer un produit sans le vouloir. À l'inverse, `searchProduits` et `updateProduit` utilisent POST. |
| 13 | Toutes les routes | Codes HTTP faux : `200` pour « introuvable » (au lieu de `404`), `200` pour une création (au lieu de `201`), `200 "Produit supprime"` même si l'id n'existe pas, `500` pour une entrée invalide (au lieu de `400`). Format de réponse différent à chaque route (liste, `Map`, `String`...). |

### 4. Qualité du code

| # | Problème |
| --- | --- |
| 14 | Le contrôleur appelle le repository directement (contourne le service) ; injection par champ `@Autowired` ; `prix_unitaire` en snake_case alors que le reste est en camelCase ; prix en `double` (erreurs d'arrondi sur de l'argent) ; date stockée en `String` au format français ; statut en entier magique (1, 2, 3) ; recherche qui charge toute la table en mémoire puis plante (`NullPointerException`, erreur 500) si un produit n'a pas de nom ; aucun test. |

## Corrections apportées

Les 14 problèmes sont corrigés. Les fonctionnalités sont les mêmes (lister, chercher, créer, modifier, supprimer, sortir du stock, statistiques), mais exposées proprement.

### Nouvelles routes

J'ai remplacé les verbes dans les URL par **une seule ressource `/api/v1/produits`**. C'est la méthode HTTP qui dit l'action. Le `/v1` permet de faire évoluer l'API plus tard sans casser les clients existants.

| Avant | Après | Code HTTP de succès | Pourquoi ce choix |
| --- | --- | --- | --- |
| `GET /api/getAllProduits` | `GET /api/v1/produits` | 200 | La ressource est un nom au pluriel |
| `POST /api/searchProduits` | `GET /api/v1/produits?categorie=…&motCle=…` | 200 | Une recherche ne modifie rien → GET avec des paramètres de requête (URL partageable, mise en cache possible) |
| `GET /api/getProduitById?id=` | `GET /api/v1/produits/{id}` | 200, sinon **404** | L'id identifie la ressource → il va dans le chemin |
| `POST /api/createProduit` | `POST /api/v1/produits` | **201** + en-tête `Location` | 201 = « créé », `Location` donne l'URL du nouveau produit |
| `POST /api/updateProduit` | `PUT /api/v1/produits/{id}` | 200, sinon 404 | PUT = remplacer une ressource existante, idempotent |
| `GET /api/deleteProduit?id=` | `DELETE /api/v1/produits/{id}` | **204**, sinon 404 | Un GET ne doit jamais supprimer |
| `GET /api/Produit/decrementerStock` | `POST /api/v1/produits/{id}/sorties-stock` + `{"quantite": n}` | 200, sinon **409** | Action qui modifie l'état et n'est pas idempotente → POST |
| `GET /api/tout` | `GET /api/v1/statistiques` | 200 | Seulement des chiffres métier, plus aucune config |

### Ce que j'ai changé, fichier par fichier

- **`application.properties`** — `include-stacktrace=never`, `include-message=never`, `include-exception=false`. *Pourquoi :* le client n'a pas à connaître l'intérieur du serveur. Le détail reste dans les logs.
- **`exception/GestionnaireErreurs.java`** (nouveau) — un `@RestControllerAdvice` qui transforme chaque exception en réponse **Problem Details** (RFC 9457 : `type`, `title`, `status`, `detail`). 404 pour un produit introuvable, 409 pour un conflit, 400 avec la liste des champs invalides, 500 avec un message neutre. *Pourquoi :* un seul endroit pour les erreurs, un format identique partout, au lieu de `try/catch` qui renvoient 200.
- **`dto/ProduitRequest`, `ProduitResponse`, `SortieStockRequest`, `StatistiquesResponse`** (nouveaux) — des `record` Java qui séparent ce que le client **envoie** de ce qu'il **reçoit**. *Pourquoi :* `ProduitRequest` n'a pas de champ `id` ni `dateCreation`, donc le mass assignment est impossible. `ProduitResponse` n'a pas de `prixAchat`, donc la marge n'est plus exposée.
- **Validation (`spring-boot-starter-validation`)** — `@NotBlank` sur le nom et la référence, prix ≥ 0,01 €, stock ≥ 0, quantité de sortie `@Positive`. *Pourquoi :* refuser les données absurdes à l'entrée (400) plutôt que de les enregistrer.
- **`model/Produit.java`** — `prix_unitaire` renommé `prixUnitaire` ; prix en `BigDecimal` au lieu de `double` ; `dateCreation` en `LocalDateTime` (JSON au format ISO 8601) fixée par le serveur via `@PrePersist` ; `statutCode` remplacé par l'enum `StatutProduit` (`EN_VENTE`, `EPUISE`, `RETIRE`) ; `reference` unique en base. *Pourquoi :* un `double` ne sait pas représenter 0,1 exactement, ce qui est un vrai problème pour de l'argent. Une enum se lit mieux qu'un « 3 » et la base refuse les valeurs inconnues.
- **`repository/ProduitRepository.java`** — une requête JPQL `rechercher` qui filtre en base, et un `decrementerStock` en **une seule requête SQL** : `UPDATE … SET stock = stock - :q WHERE id = :id AND stock >= :q`. *Pourquoi :* le test « stock suffisant » et la soustraction sont atomiques. Deux commandes simultanées ne peuvent plus passer le stock en négatif. Si la requête modifie 0 ligne, le service renvoie 409.
- **`service/ProduitService.java`** — toute la logique métier est ici, avec `@Transactional`. `remplacer` vérifie que le produit existe (sinon 404) au lieu d'en créer un. `sortirDuStock` passe le produit en `EPUISE` quand le stock tombe à 0 et refuse un produit `RETIRE`. Injection par constructeur.
- **`controller/ProduitController.java`** — ne parle plus qu'au service, plus au repository. *Pourquoi :* respecter les couches ; le contrôleur gère HTTP, le service gère le métier.
- **`CatalogueApplication.java`** — données de départ adaptées. Le casque audio (ancien `statutCode` 3) devient `RETIRE`.

### Ce que je n'ai pas fait (hors périmètre du TP)

- **Authentification** : `/statistiques` et les routes d'écriture devraient être réservées à un admin (Spring Security + JWT). Je ne l'ai pas ajoutée, il n'y a pas de notion d'utilisateur dans le TP.
- **Pagination** de la liste (`?page=0&size=20`), utile dès qu'il y a beaucoup de produits.
- **Documentation OpenAPI / Swagger** générée automatiquement.

## Tests et vérification

Résultat : **15 tests automatiques sur 15 passent** (`mvn package` → `BUILD SUCCESS`), et les mêmes requêtes `curl` qu'avant donnent maintenant la bonne réponse.

### Avant / après sur les mêmes requêtes

| Cas testé | API d'origine | API corrigée |
| --- | --- | --- |
| Produit id 999 | 200 + `java.util.NoSuchElementException` | **404** `"Aucun produit avec l'id 999"` |
| Créer avec `"id":2` | 200, la souris est écrasée | **201**, nouveau produit id 6, la souris est intacte |
| Créer avec `{}` | 200, produit vide créé | **400** avec la liste des champs manquants |
| Sortie de 10 sur un stock de 4 | 200, stock = -6 | **409** `"Stock insuffisant : demande 10, disponible 4"` |
| Sortie de -1000 | 200, stock = 1050 | **400** |
| Modification partielle `{"stock":5}` | 200, nom et prix effacés | **400**, produit inchangé |
| Supprimer id 999 | 200 `"Produit supprime"` | **404** |
| Statistiques | URL de la base, user `sa`, version Java | `{"nombreProduits":6,"valeurStockAuPrixAchat":5836.00}` |
| JSON mal formé | 400 avec pile d'appels | **400** `"Failed to read request"`, sans détail technique |

### Tests automatiques

Le fichier `src/test/java/fr/ynov/catalogue/ProduitApiTest.java` (il n'y avait aucun test avant) lance l'application complète avec `@SpringBootTest` et appelle l'API via `MockMvc`. Chaque test correspond à un problème du tableau « Problèmes trouvés », pour éviter qu'il revienne plus tard (test de non-régression). La base est remise à zéro entre chaque test (`@DirtiesContext`).

Pour les relancer :

```
cd tp-api-ynov
mvn test
```

Pour lancer l'API puis l'appeler à la main :

```
mvn spring-boot:run
curl http://localhost:8088/api/v1/produits
curl -X POST -H "Content-Type: application/json" -d '{"quantite":2}' http://localhost:8088/api/v1/produits/1/sorties-stock
```

## Ce que j'ai appris

Une API qui « marche » n'est pas forcément une bonne API : celle-ci répondait à toutes les requêtes, mais mentait au client sur ce qui s'était passé et le laissait casser les données.

- **Le code HTTP fait partie de la réponse.** Un client (front, appli mobile, autre service) se base dessus pour savoir si ça a marché. Renvoyer 200 avec `"status":"error"` dans le corps l'oblige à lire chaque réponse pour deviner.
- **Ne jamais exposer l'entité JPA directement.** Les DTO en entrée et en sortie protègent à la fois contre le mass assignment et contre la fuite de champs internes.
- **La sécurité commence par ne rien montrer.** Pile d'appels, nom d'exception, URL de base : chacun aide un attaquant.
- **Les règles métier se vérifient côté serveur et de façon atomique.** Un stock qui ne doit pas être négatif se garantit dans la requête SQL elle-même, pas par un `if` en Java qui peut être contourné par deux requêtes simultanées.
- **Prouver avant de corriger.** Reproduire chaque bug avec `curl` m'a évité de « corriger » des choses qui marchaient, et les tests automatiques gardent la preuve que c'est corrigé.

Les modifications sont dans le dépôt `tp-api-ynov` (non commitées) ; `git diff` montre tout ce qui a changé.
