# Pont Notion

> Fonctionnalité du fork (branche `notion-bridge`), absente d'AnkiDroid officiel.

Un assistant (Claude, sur le téléphone) ajoute des notes dans AnkiDroid sans import de fichier, en passant par
Notion :

1. l'appli publie son **catalogue** (types de notes et paquets) dans deux bases Notion ;
2. Claude écrit les notes à importer dans la base « Boîte Anki » ;
3. l'appli importe ces notes, puis met à jour leur statut dans Notion.

---

## Plan

Écrit avant le code, après exploration du dépôt.

### Version et modules

- AnkiDroid `2.26.0alpha16` (`AnkiDroid/build.gradle.kts`), moteur Anki `26.09.4`
  (`io.github.david-allison:anki-backend-core:0.1.77-anki26.09.4`).
- Branche de départ : `feat/card-notifications` (le fork, avec ses notifications de cartes et ses outils
  « Français & Anglais »). La branche `notion-bridge` part de là.
- Code de l'appli : `AnkiDroid/src/main/java/com/ichi2/anki/…` ; libanki : `libanki/src/main/java/com/ichi2/anki/libanki/` ;
  accès à la collection : `anki-common/src/main/kotlin/com/ichi2/anki/CollectionManager.kt`.
- Chaînes : anglais dans `common/android/src/main/res/values/NN-*.xml`, français dans `values-fr/` (fichiers
  numérotés). Le fork a déjà `21-card-notifications.xml` et `22-learning-tools.xml` : le pont aura
  `23-notion-bridge.xml`.

### Accès à la collection (noms exacts)

- `CollectionManager.withCol { … }` : file d'attente série, ouvre la collection à la demande.
- `undoableOp { … }` (`anki-common/.../observability/OpChangesNotifier.kt`) : `withCol` + notification des
  abonnés de `ChangeManager` (liste des paquets, navigateur…) ; le bloc doit renvoyer un `OpChanges`.
- Opérations longues : `CollectionManager.collectionLease` / `flowOfCollectionLease` (`CollectionOperation.SYNC`,
  `FULL_DOWNLOAD`, `FULL_UPLOAD`, `IMPORT_COLLECTION_PACKAGE`…), et `tryWithCol { }` qui renvoie `null` tant qu'une
  telle opération tient la collection. **Mécanisme retenu** : pas de cycle si un bail est en cours, et tous les
  accès à la collection du cycle passent par `tryWithCol` (le cycle s'arrête proprement s'il reçoit `null`).
  Stockage non choisi (`CollectionHelper.storageDecision == Undecided`) : pas de cycle.
- Paquets (`Decks`) : `allNamesAndIds(skipEmptyDefault, includeFiltered)` (`skipEmptyDefault = true` masque
  « Default » vide et sans sous-paquet), `id(name, create = true)` (crée la hiérarchie), `getLegacy(did)`,
  `isFiltered(did)`, `name(did)`.
- Types de notes (`Notetypes`) : `all()`, `get(id)`, `useCount(nt)`. `NotetypeJson` : `id`, `name`,
  `fieldsNames`, `templates` (`CardTemplate.name`, `qfmt`, `afmt`), `css`, `isCloze`, `mod`.
- Notes : `newNote(notetype)`, `note.setField(i, v)`, `note.tags`, `addNote(note, deckId)` (renvoie
  `OpChangesWithCount`), `findNotes(query)`, `getNote(id)`, SQL brut `col.db.query / queryScalar / queryLongList`.
- Doublons : vérification native `note.fieldsCheck(col)` (`NoteFieldsCheckResponse.State.DUPLICATE`), puis
  l'ID du doublon par la recherche native `dupe:` construite avec `SearchNode.Dupe` (`buildSearchString`), sans
  échappement manuel.

### Bibliothèques présentes

- HTTP : OkHttp 5 (`HttpFetcher.getOkHttpBuilder(false)`).
- JSON : `kotlinx.serialization.json` (déjà une dépendance) ; `org.json` est utilisé par libanki.
- WorkManager : présent (`work-runtime-ktx`, `work-testing`), comme pour les notifications de cartes.
- Secrets : **aucun stockage chiffré** dans le dépôt (la clé AnkiWeb est dans les préférences). `allowBackup="true"`
  sans règles d'exclusion : toutes les préférences partent dans les sauvegardes Android. **Choix** : le token est
  chiffré en AES-GCM avec une clé du Keystore Android (non exportable) et écrit dans `noBackupFilesDir`, qui est
  exclu des sauvegardes automatiques. Pas de `security-crypto` (déprécié par Google), pas de changement des règles
  de sauvegarde existantes.
- Réglages : XML `res/xml/preferences_*.xml` + `SettingsFragment` ; entrées dans `preference_headers.xml`,
  `HeaderFragment` (index de recherche et surlignage), `Preferences.getFragmentFromXmlRes` ; tests
  `PreferenceFragmentsProvider` et `PreferencesAnalyticsTest` à compléter.
- Notifications : enum `NotificationChannel` (canal ajouté : `NOTION_BRIDGE`) et `NotificationId`.
- Navigateur filtré : `BrowserDestination.Search(query, allDecks = true).toIntent(context)`.
- Logs : Timber.
- Tests : Robolectric (`RobolectricTest`, collection en mémoire ou sur disque), `runTest`, `editPreferences`,
  mockk, `work-testing`. **Pas d'outil de mock HTTP** : ajout de `com.squareup.okhttp3:mockwebserver3`
  (même version qu'OkHttp, tests uniquement).

### Logique après import (personnalisations du fork)

- Types de notes du fork : Citation, Idée, Sujet de dissertation, Vocabulaire anglais, Faux ami, Verbe à particule,
  Grammaire anglaise (`learning/notetypes/LearningNoteTypes.kt`).
- **L'import CSV ne déclenche aucune logique sur mesure.** Il passe par la page d'import du moteur
  (`pages/CsvImporter.kt`) et rien ne s'abonne à la fin d'un import. Les notes « Idée » ne sont pas générées
  après un import : elles le sont **à la demande**, par le bouton « Mettre à jour les cartes » de la carte des
  idées (`IdeasNetwork.syncIdeaNotes()`, appelé seulement par `IdeasFragment`).
- **Donc l'import Notion ne déclenche rien de plus non plus**, pour faire exactement comme l'import CSV. Les
  Citation importées par Notion apparaissent dans la carte des idées comme les autres, et leurs notes Idée sont
  créées au prochain « Mettre à jour les cartes ». Claude ne crée jamais de note Idée.

### API Notion

- Version la plus récente : `2026-12-01` (sortie le 30/11/2026). Elle ne renvoie plus que le titre des pages dans
  `POST /v1/data_sources/{id}/query`, sauf avec `filter_properties` (IDs de propriétés).
- **Version retenue : `2025-09-03`**, la version des *data sources* demandée par le cahier des charges : les
  requêtes renvoient toutes les propriétés, et aucune requête du pont n'utilise ce que les versions suivantes
  ont changé (`after`, `archived`, statut, markdown, personnes, fichiers). Elle est centralisée dans
  `NotionClient.NOTION_VERSION`.
- Endpoints utilisés : `GET /v1/users/me` (validité du token), `GET /v1/data_sources/{id}` (schéma : vérifie
  le contrat et l'orthographe exacte des options de `Statut`), `POST /v1/data_sources/{id}/query`,
  `GET /v1/databases/{id}` (résolution d'un data source en 404), `POST /v1/pages` (parent `data_source_id`,
  `children` ≤ 100), `PATCH /v1/pages/{id}`, `GET /v1/pages/{id}`, `GET`/`PATCH /v1/blocks/{id}/children`,
  `DELETE /v1/blocks/{id}`.
- Une page renvoie au plus 25 références par relation (`has_more`) : le pont exige exactement 1 page sans
  `has_more`. La limite de 25 du texte enrichi concerne les mentions, pas les segments : les segments de
  `Champs` sont tous présents.

### Commandes du dépôt

```
./gradlew :AnkiDroid:compilePlayDebugKotlin
./gradlew :AnkiDroid:ktlintFormat
./gradlew lintAll ktLintCheck lint-rules:test
./gradlew :AnkiDroid:testPlayDebugUnitTest -PtestMaxParallelForks=2 --max-workers=2
./gradlew assemblePlayDebug
```

### Organisation du code

Package `com.ichi2.anki.notionbridge` :

| Fichier | Rôle |
|---|---|
| `NotionClient.kt` | HTTP, version, en-têtes, 3 req/s, retries (429 `Retry-After`, 5xx), timeouts 30 s, pagination |
| `NotionModels.kt` | Constructeurs de propriétés et de blocs, découpage du texte enrichi, lecture des propriétés |
| `NotionBridgeSettings.kt` | Réglages, résumé du dernier cycle |
| `NotionTokenStore.kt` | Token chiffré (Keystore + `noBackupFilesDir`) |
| `Catalog.kt` | Lecture du catalogue dans la collection (types, paquets, exemples, empreinte, type habituel) |
| `CatalogPublisher.kt` | Étapes 1 et 2 |
| `InboxImporter.kt` | Étape 3 (validation des `Champs`, doublons, ajout, statuts) |
| `ImportRegistry.kt` | Registre local page → note (fichier JSON privé, 1 an) |
| `NotionBridge.kt` | Orchestrateur, mutex, notification (étape 4) |
| `NotionBridgeWorker.kt` | WorkManager périodique (15 min) et ponctuel |
| `preferences/NotionBridgeSettingsFragment.kt` | Écran « Pont Notion » |

### Écarts avec le cahier des charges

- **Version Notion** : `2025-09-03` plutôt que `2026-12-01`, la plus récente (voir plus haut).
- **« Archiver » les pages en double** : leur case `Archivé` est cochée, rien n'est mis à la corbeille.
- **Post-import** : rien à déclencher (voir « Logique après import »).
- **Registre local** : fichier JSON privé plutôt que Room (absent du dépôt) ; les entrées sont gardées 1 an.
- **Essais** : le pont n'a pas pu être essayé contre la vraie API Notion (pas de token dans cet environnement) ;
  il est testé contre un faux serveur Notion (MockWebServer). Le schéma des 3 bases a été vérifié en lecture seule
  (noms et types des propriétés, options de `Statut`) : il correspond au contrat.
- **Options de `Statut`** : leur orthographe exacte est lue dans le schéma de la boîte à chaque cycle (comparaison
  sans tenir compte de la normalisation Unicode), puis utilisée pour le filtre et les mises à jour.
- **Résolution d'un data source en 404** : le data source retrouvé est utilisé pour le cycle, mais le réglage n'est
  pas réécrit (il le sera par l'utilisateur s'il le souhaite).

---

## Fonctionnement

`NotionBridge.runOnce()` (un mutex : jamais deux cycles à la fois) :

0. Pas de cycle sans token, si le stockage de la collection n'est pas choisi, ou si une opération longue (synchro
   AnkiWeb, téléchargement complet…) tient la collection. Les 3 data sources sont vérifiés
   (`GET /v1/data_sources/{id}`) ; en 404 : `GET /v1/users/me` (token valide ?) puis `GET /v1/databases/{id}`.
1. **Types de notes** : une requête de liste complète, correspondance `Notetype ID → page` (doublons : la plus
   ancienne est gardée, les autres passent en `Archivé`), création des pages manquantes, `PATCH` des seules
   propriétés modifiées, corps réécrit si l'empreinte a changé, pages des types disparus en `Archivé`.
2. **Paquets** : même logique avec `Deck ID` ; un paquet renommé garde sa page.
3. **Boîte** : les pages `À importer`, de la plus ancienne à la plus récente (voir « Contrat »).
4. **Retour** : notification « Notion : N notes importées, M erreurs » (un appui ouvre le navigateur sur
   `tag:via_claude added:1`, ou la liste des paquets sans le tag) ; la liste des paquets se rafraîchit par
   `ChangeManager` (ajout des notes par `undoableOp`).

`Dernière synchro` n'est réécrite que si une autre propriété change, ou si elle date de plus de 24 h.

**Déclencheurs** : WorkManager toutes les 15 min (réseau connecté, nom unique `notionBridge`, politique KEEP, actif
seulement avec un token et la synchro automatique) ; retour de la liste des paquets au premier plan si le dernier
cycle date de plus de 2 min (travail unique `notionBridgeNow`) ; « Synchroniser maintenant » dans les réglages et
« Importer depuis Notion » dans le menu ⋮ de la liste des paquets.

**Empreinte** : SHA-256 (hex minuscule) du corps publié, sous forme canonique : pour chaque bloc, dans l'ordre,
`type`, `langage` (vide hors blocs de code) et `texte` séparés par `U+001F`, les blocs séparés par `U+001E`
(`Catalog.fingerprint`). Les exemples en font partie : une nouvelle note change l'empreinte.

**Sécurité** : le token est chiffré (AES-GCM, clé non exportable du Keystore Android) dans `noBackupFilesDir`,
jamais dans les préférences, les sauvegardes, les exports ni les logs. Les logs (`Timber`, tag `NotionBridge`)
ne contiennent que des IDs et des compteurs. Le registre local des imports est
`files/notion_bridge/imports.json` (ID de page → ID de note, gardé 1 an).

---

## Contrat des 3 bases (FIGÉ)

Claude (dans le chat) lit et écrit ces bases avec ces noms exacts. Les noms de propriétés, les valeurs de `Statut`,
le format JSON de `Champs` et la structure du corps des pages de types sont un contrat : n'en change aucun.

Page parente : « Anki ↔ Claude », ID `42f0635c-b169-815c-9a44-ed96870b4435`. L'intégration interne est connectée
à cette page, et les trois bases en héritent.

| Base | Database ID | Data source ID | Écrite par |
|---|---|---|---|
| Types de notes Anki | `42f0635c-b169-8118-8814-f78cfc9c0cfa` | `42f0635c-b169-813a-98e2-000bb55b35d4` | l'appli |
| Paquets Anki | `42f0635c-b169-81d4-acf0-d9779357b5d4` | `42f0635c-b169-812f-8c73-000bcf308a45` | l'appli |
| Boîte Anki | `42f0635c-b169-8166-b5d3-dcec99533aa6` | `42f0635c-b169-8195-91e7-000b38b3ba2b` | Claude (l'appli ne modifie que Statut, Erreur, Note ID) |

### Types de notes Anki (une page par type de note)

| Propriété | Type Notion | Contenu |
|---|---|---|
| `Nom` | title | nom du type de note |
| `Notetype ID` | rich_text | ID Anki, en texte |
| `Champs` | rich_text | noms des champs dans l'ordre, séparés par ` \| ` |
| `Cloze` | checkbox | true si c'est un type texte à trous |
| `Nb notes` | number | nombre de notes de ce type |
| `Empreinte` | rich_text | SHA-256 (hex) du contenu publié dans le corps |
| `Dernière synchro` | date (avec l'heure) | horodatage de la dernière mise à jour |
| `Archivé` | checkbox | true si le type n'existe plus dans la collection |

Corps de la page, dans cet ordre :

1. `heading_2` « Champs », puis un `bulleted_list_item` par champ (nom exact).
2. `heading_2` « Exemples », puis un bloc `code` (`json`) : tableau JSON des 3 notes les plus récentes (ID de
   note décroissant) : `[{"paquet": "<nom complet>", "tags": "<tags séparés par des espaces>", "champs": {"<champ>": "<valeur HTML brute>", ...}}]`.
3. Pour chaque modèle de carte : `heading_2` « Modèle : <nom du modèle> », `heading_3` « Recto » + `code`
   (`html`) avec `qfmt`, `heading_3` « Verso » + `code` (`html`) avec `afmt`.
4. `heading_2` « CSS », puis un bloc `code` (`css`).

Au-delà de 100 segments de 1 900 caractères, un bloc de code est tronqué et finit par `/* tronqué */`.

### Paquets Anki (une page par paquet, tous niveaux)

| Propriété | Type Notion | Contenu |
|---|---|---|
| `Nom complet` | title | nom complet avec `::`, caractère pour caractère |
| `Deck ID` | rich_text | ID Anki, en texte |
| `Type de note habituel` | rich_text | type de note qui a le plus de notes directement dans ce paquet (égalité : ordre alphabétique) ; vide sans note |
| `Nb notes` | number | notes directement dans ce paquet (cartes dans un paquet filtré comptées dans leur paquet d'origine) |
| `Dernière synchro` | date (avec l'heure) | horodatage |
| `Archivé` | checkbox | true si le paquet n'existe plus |

Les paquets filtrés sont exclus, ainsi que « Default » s'il est vide et sans sous-paquet.

### Boîte Anki (une page = une note à importer)

| Propriété | Type Notion | Rôle |
|---|---|---|
| `Titre` | title | premier champ en texte brut, pour toi ; l'appli l'ignore |
| `Paquet` | relation → Paquets Anki | paquet cible (exactement 1 page) |
| `Nouveau paquet` | rich_text | nom complet d'un paquet à créer, seulement si `Paquet` est vide |
| `Type de note` | relation → Types de notes Anki | type de note (exactement 1 page) |
| `Champs` | rich_text | objet JSON `{"<nom du champ>": "<valeur HTML>"}` |
| `Tags` | rich_text | tags séparés par des espaces |
| `Lot` | rich_text | nom du lot ; ignoré |
| `Statut` | select : `Brouillon`, `À importer`, `Importé`, `Erreur` | l'appli ne traite que `À importer` |
| `Erreur` | rich_text | message d'erreur écrit par l'appli, en français |
| `Note ID` | rich_text | ID de la note créée, écrit par l'appli |
| `Créé le` | created_time | ordre d'import |

Pour chaque page `À importer`, de la plus ancienne à la plus récente, sans qu'une erreur bloque les autres :

1. **Déjà importée** (registre local) : la page repasse en `Importé` avec son `Note ID`, sans nouvel import.
2. **Type de note** : la relation contient exactement 1 page, résolue en type local ; sinon `Erreur`
   « Type de note introuvable ». Jamais de type de repli, jamais de création de type.
3. **Paquet** : 1 page dans `Paquet` (le paquet doit exister) ou un nom dans `Nouveau paquet` (créé avec sa
   hiérarchie) ; les deux vides, les deux remplis ou plusieurs pages : `Erreur`. Jamais de paquet de repli.
4. **Champs** : concaténation de tous les segments de `Champs` ; si la propriété est vide, le premier bloc `code`
   de la page. Erreur si le JSON est invalide ou n'est pas un objet de chaînes, si une clé n'est pas un champ du
   type (le message liste les champs valides), si le premier champ est vide, ou si un texte à trous n'a aucun
   `{{c`. Les champs absents restent vides ; les valeurs sont insérées telles quelles (HTML, `\( … \)`,
   `\[ … \]`, `{{c1::…}}`), seulement `trim()`.
5. **Tags** : découpés sur les espaces ; `via_claude` ajouté si l'option est activée.
6. **Doublon** (vérification native d'Anki : même type, même premier champ) : `Erreur` « Doublon de la note <id> ».
7. **Ajout** dans le paquet (annulable), **puis** enregistrement local, **puis** `Statut = Importé`, `Note ID`,
   `Erreur` vidée.

Une erreur réseau arrête le cycle proprement ; le suivant reprend, sans doublon grâce au registre local.

Après un import, aucune logique supplémentaire n'est déclenchée, comme pour l'import CSV : les notes « Idée » sont
générées par « Mettre à jour les cartes » dans la carte des idées.

---

## Configuration

1. Sur <https://www.notion.so/profile/integrations>, **Nouvelle intégration** : type **Interne**, l'espace de
   travail de la page « Anki ↔ Claude ». Capacités : *Lire le contenu*, *Mettre à jour le contenu*, *Insérer du
   contenu*. Enregistre.
2. Copie le **secret d'intégration interne** (il commence par `ntn_`).
3. Dans Notion, ouvre la page **« Anki ↔ Claude »** › menu `⋯` › **Connexions** › ajoute ton intégration. Les
   trois bases en héritent.
4. Dans AnkiDroid : **Paramètres › Pont Notion › Token d'intégration**, colle le secret. Il est chiffré sur le
   téléphone et n'est plus jamais affiché (laisse le champ vide pour le supprimer).
5. Les 3 data sources sont préremplis. « Synchro automatique » et « Ajouter le tag via_claude » sont activés par
   défaut.
6. **Synchroniser maintenant** : le résumé « Dernier cycle » indique la date, les notes importées, les erreurs et
   la dernière erreur technique (« Intégration non connectée à la page Anki ↔ Claude », token invalide, réseau…).

---

## Plan de test manuel

1. **Catalogue** : *Synchroniser maintenant*, puis vérifier dans Notion :
   - la base « Types de notes Anki » a une page par type, avec ses champs, ses exemples, ses modèles et son CSS ;
   - la base « Paquets Anki » a une page par paquet, avec les noms exacts (par exemple
     `Maths MPI*::05 · Séries entières (550)`), le nombre de notes et le type habituel ;
   - un deuxième *Synchroniser maintenant* ne change rien (les dates de `Dernière synchro` restent les mêmes).
2. **Import** : créer à la main une ligne dans « Boîte Anki » (`Type de note` → une page, `Paquet` → une page,
   `Champs` → un objet JSON, `Statut` → `À importer`), synchroniser, puis vérifier :
   - la ligne passe en `Importé`, avec son `Note ID` ;
   - la note est dans le bon paquet, avec le tag `via_claude` ;
   - la carte a **exactement le même rendu** que les autres cartes du même type ;
   - la notification « Notion : 1 note importée, 0 erreur » ouvre le navigateur sur cette note.
3. **Erreurs**, une ligne chacune, toutes dans le même cycle (aucune ne bloque les autres) :
   - JSON invalide (virgule en trop) → « JSON invalide dans « Champs » : … » ;
   - champ inconnu → « Champ inconnu : « X ». Champs valides : … » ;
   - premier champ vide → « Le premier champ « … » est vide. » ;
   - type texte à trous sans `{{c1::…}}` ;
   - `Type de note` vide → « Type de note introuvable » ;
   - `Paquet` et `Nouveau paquet` vides, puis les deux remplis ;
   - `Nouveau paquet` = `Test::Sous::Paquet` → la hiérarchie est créée ;
   - même premier champ qu'une note existante → « Doublon de la note <id> » ;
   - `Champs` vide et un bloc de code JSON dans le corps de la page → importé ;
   - remettre une ligne `Importé` en `À importer` → elle repasse en `Importé` sans nouvelle note ;
   - mode avion pendant une synchro → « Réseau indisponible » dans « Dernier cycle », reprise au cycle suivant ;
   - token faux → « Token Notion invalide ou révoqué » ;
   - intégration retirée de la page → « Intégration non connectée à la page Anki ↔ Claude ».

---

## Reste à faire (hors v1)

- Modifier ou supprimer des notes existantes depuis Notion, les médias (images, audio), la synchro des révisions
  dans l'autre sens.
- Passer à la version d'API `2026-12-01` (avec `filter_properties`) si Notion abandonne `2025-09-03`.
