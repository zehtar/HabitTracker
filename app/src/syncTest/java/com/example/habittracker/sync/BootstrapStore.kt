package com.example.habittracker.sync

import android.content.Context
import android.util.AtomicFile
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal class BootstrapStore(context: Context, private val access: Access) {
    private val key = UUID.nameUUIDFromBytes((access.device.toString() + access.endpoint.pin).toByteArray())
    private val file = AtomicFile(File(context.noBackupFilesDir, "synthetic-bootstrap-$key.json"))

    init { check(context.packageName == "com.example.habittracker.synctest") }

    fun run(action: String): BootstrapView = synchronized(lock) {
        val state = if (file.baseFile.exists() || File(file.baseFile.path + ".bak").exists())
            JSONObject(file.readFully().toString(Charsets.UTF_8))
        else JSONObject().put("device", access.device.toString())
        check(state.getString("device") == access.device.toString())
        val flow = BootstrapFlow(state) { text ->
            val output = file.startWrite()
            try {
                output.write(text.toByteArray())
                file.finishWrite(output)
            } catch (e: Exception) {
                file.failWrite(output)
                throw e
            }
            check(file.readFully().toString(Charsets.UTF_8) == text)
        }
        val api = HomeTransport().exchangeFor(access)
        when (action) {
            "prepare" -> flow.prepare()
            "edit" -> flow.edit(if (state.getInt("minutes") == 30) 45 else 30)
            "preview" -> flow.preview(api, System.currentTimeMillis())
            "commit" -> {
                flow.commit(api, System.currentTimeMillis())
                flow.finish(api)
            }
            "finish" -> flow.finish(api)
            "read" -> Unit
            else -> error("Unknown bootstrap action")
        }
        flow.view()
    }

    private companion object { val lock = Any() }
}
