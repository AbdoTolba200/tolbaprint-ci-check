package com.mtolba.printerhubpro.brain.memory

import android.content.Context
import com.mtolba.printerhubpro.brain.memory.room.BrainMemoryDatabase
import com.mtolba.printerhubpro.brain.memory.room.RoomMemoryRepository

/** Everything the app needs from the memory module, built once on top of the Room database. */
class BrainMemoryHandles(
    val store: LearningStore,
    /** Give this to BrainRouter as `memory`, and to PrintFlowController as the history source. */
    val memory: BrainMemory,
    /** Call from the Flutter bridge for the memory* methods (see MemoryDataApi.handles). */
    val dataApi: MemoryDataApi
)

object BrainMemoryFactory {
    @Volatile
    private var instance: BrainMemoryHandles? = null

    fun get(context: Context): BrainMemoryHandles =
        instance ?: synchronized(this) {
            instance ?: build(context).also { instance = it }
        }

    private fun build(context: Context): BrainMemoryHandles {
        val repo = RoomMemoryRepository(BrainMemoryDatabase.get(context))
        val store = LearningStore(repo, HashedNgramEmbedder())
        return BrainMemoryHandles(store, BrainMemory(store), MemoryDataApi(store))
    }

    /** After the user resets everything and also wants the file gone. Rebuilds on the next [get]. */
    fun dropDatabase(context: Context): Boolean = synchronized(this) {
        instance = null
        BrainMemoryDatabase.deleteDatabaseFiles(context)
    }
}
