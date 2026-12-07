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
- **Données de démonstration** : le pont n'a pas pu être essayé contre la vraie API Notion (pas de token dans
  cet environnement) ; il est testé contre un faux serveur Notion (MockWebServer).
