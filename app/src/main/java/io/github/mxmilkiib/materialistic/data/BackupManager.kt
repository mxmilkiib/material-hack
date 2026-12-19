/*
 * Copyright (c) 2026 mxmilkiib
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package io.github.mxmilkiib.materialistic.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import androidx.annotation.VisibleForTesting
import androidx.annotation.WorkerThread
import io.reactivex.rxjava3.core.Single
import io.reactivex.rxjava3.core.Scheduler
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.io.OutputStream

/**
 * Versioned JSON backup of user state: favorites, read history, and
 * preferences. Restore is a merge - existing local rows always win over
 * older backup copies, so importing never loses data
 */
class BackupManager(
    private val database: MaterialisticDatabase,
    private val ioScheduler: Scheduler) {

  companion object {
    const val FORMAT_VERSION = 1
    private const val KEY_VERSION = "version"
    private const val KEY_CREATED = "created"
    private const val KEY_FAVORITES = "favorites"
    private const val KEY_READ = "read"
    private const val KEY_PREFERENCES = "preferences"
    private const val KEY_ID = "id"
    private const val KEY_TYPE = "type"
    private const val KEY_TITLE = "title"
    private const val KEY_URL = "url"
    private const val KEY_TIME = "time"
    private const val KEY_VALUE_TYPE = "t"
    private const val KEY_VALUE = "v"

    // Account identity is meaningless without its AccountManager credentials,
    // which never leave the device
    private val EXCLUDED_PREFERENCE_KEYS = setOf("pref_username")
  }

  class FormatException(message: String) : Exception(message)

  data class Result(val favorites: Int, val read: Int, val preferences: Int)

  fun export(context: Context, uri: Uri, sharedPreferences: SharedPreferences): Single<Result> =
      Single.fromCallable {
        context.contentResolver.openOutputStream(uri)?.use {
          writeBackup(it, sharedPreferences)
        } ?: throw FormatException("Cannot open destination")
      }.subscribeOn(ioScheduler)

  fun restore(context: Context, uri: Uri, sharedPreferences: SharedPreferences): Single<Result> =
      Single.fromCallable {
        context.contentResolver.openInputStream(uri)?.use {
          readBackup(it, sharedPreferences)
        } ?: throw FormatException("Cannot open source")
      }.subscribeOn(ioScheduler)

  @WorkerThread
  @VisibleForTesting
  internal fun writeBackup(out: OutputStream, sharedPreferences: SharedPreferences): Result {
    val favorites = database.savedStoriesDao.selectAllSync()
    val read = database.readStoriesDao.selectAllSync()
    val root = JSONObject()
    root.put(KEY_VERSION, FORMAT_VERSION)
    root.put(KEY_CREATED, System.currentTimeMillis())
    val favoritesJson = JSONArray()
    favorites.forEach {
      val item = JSONObject()
      item.put(KEY_ID, it.itemId)
      item.put(KEY_TYPE, it.type)
      item.put(KEY_TITLE, it.title)
      item.put(KEY_URL, it.url)
      item.put(KEY_TIME, it.time)
      favoritesJson.put(item)
    }
    root.put(KEY_FAVORITES, favoritesJson)
    val readJson = JSONArray()
    read.forEach { readJson.put(it.itemId) }
    root.put(KEY_READ, readJson)
    root.put(KEY_PREFERENCES, encodePreferences(sharedPreferences))
    out.write(root.toString(2).toByteArray(Charsets.UTF_8))
    return Result(favorites.size, read.size, sharedPreferences.all.size)
  }

  @WorkerThread
  @VisibleForTesting
  internal fun readBackup(input: InputStream, sharedPreferences: SharedPreferences): Result {
    val root = JSONObject(String(input.readBytes(), Charsets.UTF_8))
    val version = root.optInt(KEY_VERSION, -1)
    if (version < 1 || version > FORMAT_VERSION) {
      throw FormatException("Unsupported backup version")
    }
    var favoriteCount = 0
    root.optJSONArray(KEY_FAVORITES)?.let { array ->
      for (i in 0 until array.length()) {
        val item = array.optJSONObject(i) ?: continue
        val id = item.optString(KEY_ID)
        if (id.isEmpty()) continue
        val story = MaterialisticDatabase.SavedStory()
        story.itemId = id
        story.type = item.optString(KEY_TYPE).ifEmpty { null }
        story.title = item.optString(KEY_TITLE).ifEmpty { null }
        story.url = item.optString(KEY_URL).ifEmpty { null }
        story.time = item.optString(KEY_TIME).ifEmpty { null }
        if (database.savedStoriesDao.insertIgnore(story) != -1L) {
          favoriteCount++
        }
      }
    }
    var readCount = 0
    root.optJSONArray(KEY_READ)?.let { array ->
      for (i in 0 until array.length()) {
        val id = array.optString(i)
        if (id.isEmpty()) continue
        if (database.readStoriesDao.insertIgnore(
                MaterialisticDatabase.ReadStory(id)) != -1L) {
          readCount++
        }
      }
    }
    val preferenceCount = decodePreferences(
        root.optJSONObject(KEY_PREFERENCES), sharedPreferences)
    return Result(favoriteCount, readCount, preferenceCount)
  }

  private fun encodePreferences(sharedPreferences: SharedPreferences): JSONObject {
    val json = JSONObject()
    sharedPreferences.all.forEach { (key, value) ->
      if (key in EXCLUDED_PREFERENCE_KEYS) return@forEach
      val entry = JSONObject()
      when (value) {
        is Boolean -> {
          entry.put(KEY_VALUE_TYPE, "b")
          entry.put(KEY_VALUE, value)
        }
        is Int -> {
          entry.put(KEY_VALUE_TYPE, "i")
          entry.put(KEY_VALUE, value)
        }
        is Long -> {
          entry.put(KEY_VALUE_TYPE, "l")
          entry.put(KEY_VALUE, value)
        }
        is Float -> {
          entry.put(KEY_VALUE_TYPE, "f")
          entry.put(KEY_VALUE, value.toDouble())
        }
        is String -> {
          entry.put(KEY_VALUE_TYPE, "s")
          entry.put(KEY_VALUE, value)
        }
        is Set<*> -> {
          entry.put(KEY_VALUE_TYPE, "ss")
          val array = JSONArray()
          value.filterIsInstance<String>().forEach { array.put(it) }
          entry.put(KEY_VALUE, array)
        }
        else -> return@forEach
      }
      json.put(key, entry)
    }
    return json
  }

  private fun decodePreferences(json: JSONObject?,
                                sharedPreferences: SharedPreferences): Int {
    if (json == null) return 0
    val editor = sharedPreferences.edit()
    var count = 0
    json.keys().forEach { key ->
      if (key in EXCLUDED_PREFERENCE_KEYS) return@forEach
      val entry = json.optJSONObject(key) ?: return@forEach
      val written = when (entry.optString(KEY_VALUE_TYPE)) {
        "b" -> {
          editor.putBoolean(key, entry.optBoolean(KEY_VALUE))
          true
        }
        "i" -> {
          editor.putInt(key, entry.optInt(KEY_VALUE))
          true
        }
        "l" -> {
          editor.putLong(key, entry.optLong(KEY_VALUE))
          true
        }
        "f" -> {
          editor.putFloat(key, entry.optDouble(KEY_VALUE).toFloat())
          true
        }
        "s" -> entry.has(KEY_VALUE).also {
          if (it) editor.putString(key, entry.optString(KEY_VALUE))
        }
        "ss" -> {
          val array = entry.optJSONArray(KEY_VALUE)
          if (array == null) {
            false
          } else {
            val set = mutableSetOf<String>()
            for (i in 0 until array.length()) {
              array.optString(i).takeIf { it.isNotEmpty() }?.let { set.add(it) }
            }
            editor.putStringSet(key, set)
            true
          }
        }
        else -> false
      }
      if (written) count++
    }
    editor.apply()
    return count
  }
}
