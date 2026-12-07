// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.annotation.VisibleForTesting
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.PendingIntentCompat
import com.ichi2.anki.CollectionManager
import com.ichi2.anki.CommonPlurals
import com.ichi2.anki.CommonString
import com.ichi2.anki.DeckPicker
import com.ichi2.anki.NotificationChannel
import com.ichi2.anki.R
import com.ichi2.anki.browser.toIntent
import com.ichi2.anki.common.destinations.BrowserDestination
import com.ichi2.anki.common.permissions.canPostNotifications
import com.ichi2.anki.common.preferences.sharedPrefs
import com.ichi2.anki.common.storage.CollectionHelper
import com.ichi2.anki.common.storage.StorageDecision
import com.ichi2.anki.common.time.TimeManager
import com.ichi2.anki.notifications.NotificationId
import com.ichi2.anki.notionbridge.Catalog.deckEntries
import com.ichi2.anki.notionbridge.Catalog.notetypeEntries
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.text.Normalizer

/** What triggered a cycle */
enum class NotionBridgeTrigger {
    /** WorkManager, every 15 minutes */
    PERIODIC,

    /** AnkiDroid came back to the foreground */
    FOREGROUND,

    /** 'Sync now' or 'Import from Notion' */
    MANUAL,
}

/** The outcome of [NotionBridge.runOnce] */
sealed interface NotionBridgeResult {
    data class Done(
        val imported: Int,
        val errors: Int,
        val technicalError: String?,
    ) : NotionBridgeResult

    /** Nothing was done: a cycle is running, no token, or the collection is busy */
    data class Skipped(
        val reason: Reason,
    ) : NotionBridgeResult {
        enum class Reason { ALREADY_RUNNING, NO_TOKEN, COLLECTION_UNAVAILABLE }
    }

    /** The cycle stopped: [message] is shown in the settings */
    data class Failed(
        val message: String,
    ) : NotionBridgeResult
}

/** The result of a cycle, for a snackbar */
fun NotionBridgeResult.message(context: Context): String =
    when (this) {
        is NotionBridgeResult.Done -> NotionBridge.countsText(context, imported, errors)
        is NotionBridgeResult.Failed -> message
        is NotionBridgeResult.Skipped ->
            context.getString(
                when (reason) {
                    NotionBridgeResult.Skipped.Reason.ALREADY_RUNNING -> CommonString.notion_bridge_already_running
                    NotionBridgeResult.Skipped.Reason.NO_TOKEN -> CommonString.notion_bridge_no_token
                    NotionBridgeResult.Skipped.Reason.COLLECTION_UNAVAILABLE -> CommonString.notion_bridge_collection_unavailable
                },
            )
    }

/**
 * The Notion bridge: publishes the catalog (note types and decks) and imports the inbox.
 * See NOTION_BRIDGE.md for the Notion side, which is a contract with Claude.
 */
object NotionBridge {
    private val mutex = Mutex()

    /** For tests: replaces the Notion API and the token */
    @VisibleForTesting
    var clientFactory: ((token: String) -> NotionClient)? = null

    @VisibleForTesting
    var tokenOverride: String? = null

    fun isConfigured(context: Context): Boolean = tokenOverride != null || NotionTokenStore(context).isConfigured

    /**
     * Runs a cycle, unless one is already running: never two cycles at the same time.
     * No cycle while a long operation (a sync with AnkiWeb, a full download…) uses the collection.
     */
    suspend fun runOnce(
        context: Context,
        trigger: NotionBridgeTrigger,
    ): NotionBridgeResult {
        if (!mutex.tryLock()) return NotionBridgeResult.Skipped(NotionBridgeResult.Skipped.Reason.ALREADY_RUNNING)
        try {
            val token = tokenOverride ?: NotionTokenStore(context).get()
            if (token.isNullOrBlank()) return NotionBridgeResult.Skipped(NotionBridgeResult.Skipped.Reason.NO_TOKEN)
            if (!collectionAvailable(context)) {
                Timber.tag(NotionClient.LOG_TAG).i("cycle skipped: collection unavailable")
                return NotionBridgeResult.Skipped(NotionBridgeResult.Skipped.Reason.COLLECTION_UNAVAILABLE)
            }
            Timber.tag(NotionClient.LOG_TAG).i("cycle started (%s)", trigger)
            val client = clientFactory?.invoke(token) ?: NotionClient(token)
            val result = runCycle(context, client)
            Timber.tag(NotionClient.LOG_TAG).i("cycle ended: %s, %d requests", result, client.requestCount)
            val now = TimeManager.time.intTimeMS()
            when (result) {
                is NotionBridgeResult.Done -> {
                    NotionBridgeState.save(context, now, result.imported, result.errors, result.technicalError)
                    if (result.imported + result.errors > 0) notify(context, result)
                }
                is NotionBridgeResult.Failed -> {
                    val previous = NotionBridgeState.load(context)
                    NotionBridgeState.save(context, now, previous.imported, previous.errors, result.message)
                }
                is NotionBridgeResult.Skipped -> Unit
            }
            return result
        } finally {
            mutex.unlock()
        }
    }

    private fun collectionAvailable(context: Context): Boolean =
        CollectionHelper.storageDecision(context.sharedPrefs()) != StorageDecision.Undecided &&
            CollectionManager.collectionLease == null

    private suspend fun runCycle(
        context: Context,
        client: NotionClient,
    ): NotionBridgeResult {
        val settings = NotionBridgeSettings.load(context)
        return try {
            val sources = resolveDataSources(context, client, settings)
            val status = statusNames(sources.inboxSchema)
            val (notetypes, decks) =
                CollectionManager.tryWithCol { notetypeEntries() to deckEntries() }
                    ?: return NotionBridgeResult.Skipped(NotionBridgeResult.Skipped.Reason.COLLECTION_UNAVAILABLE)

            val publisher = CatalogPublisher(client)
            val (notetypePages, _) = publisher.publishNotetypes(sources.notetypes, notetypes)
            val (deckPages, _) = publisher.publishDecks(sources.decks, decks)

            val importer = InboxImporter(client, ImportRegistry(registryFile(context)), settings.addViaClaudeTag)
            val inbox = importer.import(sources.inbox, notetypePages, deckPages, status)
            NotionBridgeResult.Done(inbox.imported, inbox.errors, inbox.lastTechnicalError)
        } catch (e: CancellationException) {
            throw e
        } catch (e: NotConnectedException) {
            NotionBridgeResult.Failed(context.getString(CommonString.notion_bridge_error_not_connected))
        } catch (e: NotionApiException) {
            Timber.tag(NotionClient.LOG_TAG).w("cycle stopped: Notion %d %s", e.status, e.code)
            if (e.isUnauthorized) {
                NotionBridgeResult.Failed(context.getString(CommonString.notion_bridge_error_token))
            } else {
                NotionBridgeResult.Failed(context.getString(CommonString.notion_bridge_error_api, e.status, e.code.orEmpty()))
            }
        } catch (e: CollectionBusyException) {
            NotionBridgeResult.Skipped(NotionBridgeResult.Skipped.Reason.COLLECTION_UNAVAILABLE)
        } catch (e: IOException) {
            Timber.tag(NotionClient.LOG_TAG).w("cycle stopped: %s", e.javaClass.simpleName)
            NotionBridgeResult.Failed(context.getString(CommonString.notion_bridge_error_network))
        }
    }

    private class NotConnectedException : Exception()

    private class DataSources(
        val notetypes: String,
        val decks: String,
        val inbox: String,
        val inboxSchema: JsonObject,
    )

    /**
     * Checks the three data sources. A data source answering 404 with a valid token is found again
     * from its database; if that fails too, the integration isn't connected to the page.
     */
    private suspend fun resolveDataSources(
        context: Context,
        client: NotionClient,
        settings: NotionBridgeSettings,
    ): DataSources {
        suspend fun resolve(
            dataSourceId: String,
            databaseId: String,
        ): Pair<String, JsonObject> {
            try {
                return dataSourceId to client.retrieveDataSource(dataSourceId)
            } catch (e: NotionApiException) {
                if (!e.isNotFound) throw e
            }
            client.getMe() // throws if the token is invalid
            val resolved =
                try {
                    (client.retrieveDatabase(databaseId)["data_sources"] as? JsonArray)
                        ?.firstNotNullOfOrNull { it.asObject()?.string("id") }
                } catch (e: NotionApiException) {
                    if (!e.isNotFound) throw e
                    null
                } ?: throw NotConnectedException()
            Timber.tag(NotionClient.LOG_TAG).i("data source %s found from its database", resolved)
            return try {
                resolved to client.retrieveDataSource(resolved)
            } catch (e: NotionApiException) {
                if (e.isNotFound) throw NotConnectedException() else throw e
            }
        }
        val (notetypes, _) = resolve(settings.notetypesDataSource, NotionBridgeSettings.NOTETYPES_DATABASE)
        val (decks, _) = resolve(settings.decksDataSource, NotionBridgeSettings.DECKS_DATABASE)
        val (inbox, inboxSchema) = resolve(settings.inboxDataSource, NotionBridgeSettings.INBOX_DATABASE)
        return DataSources(notetypes, decks, inbox, inboxSchema)
    }

    /** The options of 'Statut' as written in Notion, compared without Unicode normalisation differences */
    @VisibleForTesting
    fun statusNames(inboxSchema: JsonObject): StatusNames {
        val options =
            (
                inboxSchema["properties"]
                    .asObject()
                    ?.get(NotionProperties.INBOX_STATUS)
                    .asObject()
                    ?.get("select")
                    .asObject()
                    ?.get("options") as? JsonArray
            ).orEmpty()
                .mapNotNull { it.asObject()?.string("name") }

        fun find(name: String) = options.firstOrNull { nfc(it) == nfc(name) } ?: name
        return StatusNames(find(StatusNames.TO_IMPORT), find(StatusNames.IMPORTED), find(StatusNames.ERROR))
    }

    private fun nfc(text: String) = Normalizer.normalize(text, Normalizer.Form.NFC)

    fun registryFile(context: Context) = File(context.filesDir, "notion_bridge/imports.json")

    /** Step 4: 'Notion: N notes imported, M errors'; tapping it opens the imported notes */
    @SuppressLint("MissingPermission") // checked by canPostNotifications
    private fun notify(
        context: Context,
        result: NotionBridgeResult.Done,
    ) {
        if (!canPostNotifications(context)) return
        val text = countsText(context, result.imported, result.errors)
        val intent =
            if (NotionBridgeSettings.load(context).addViaClaudeTag) {
                BrowserDestination.Search("tag:${InboxImporter.VIA_CLAUDE_TAG} added:1", allDecks = true).toIntent(context)
            } else {
                Intent(context, DeckPicker::class.java)
            }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val notification =
            NotificationCompat
                .Builder(context, NotificationChannel.NOTION_BRIDGE.id)
                .setSmallIcon(R.drawable.ic_star_notify)
                .setContentTitle(context.getString(CommonString.notion_bridge_title))
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(PendingIntentCompat.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT, false))
                .build()
        NotificationManagerCompat.from(context).notify(NOTIFICATION_TAG, NotificationId.NOTION_BRIDGE, notification)
    }

    /** 'N notes imported, M errors' */
    fun countsText(
        context: Context,
        imported: Int,
        errors: Int,
    ): String =
        context.getString(
            CommonString.notion_bridge_notification,
            context.resources.getQuantityString(CommonPlurals.notion_bridge_notes_imported, imported, imported),
            context.resources.getQuantityString(CommonPlurals.notion_bridge_errors, errors, errors),
        )

    private const val NOTIFICATION_TAG = "com.ichi2.anki.notion_bridge"
}
