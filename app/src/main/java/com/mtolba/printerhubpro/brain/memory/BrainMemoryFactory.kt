package com.mtolba.printerhubpro.brain.memory

import android.content.Context
import com.mtolba.printerhubpro.brain.memory.room.BrainMemoryDatabase
import com.mtolba.printerhubpro.brain.memory.room.RoomMemoryRepository

/** Everything the app needs from the memory module, built once on top of the Room database. */
class BrainMemoryHandles(
    val store: LearningStore,
    /** Give this to BrainRouter as `memory`: it is the history the router reads its suggestions from. */
    val memory: BrainMemory,
    /** Call from the Flutter bridge for the memory* methods (see MemoryDataApi.handles). */
    val dataApi: MemoryDataApi,
    /** Typed-request learning. The adapter calls overlay (read) and onFinalChoice / dismiss (write). */
    val phrases: PhraseLearning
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
        val embedder = HashedNgramEmbedder()
        val store = LearningStore(repo, embedder)
        val phrases = PhraseLearning(repo, embedder, PrefsLearningControls(context))
        return BrainMemoryHandles(store, BrainMemory(store), MemoryDataApi(store, phrases), phrases)
    }

    /** After the user resets everything and also wants the file gone. Rebuilds on the next [get]. */
    fun dropDatabase(context: Context): Boolean = synchronized(this) {
        instance = null
        BrainMemoryDatabase.deleteDatabaseFiles(context)
    }
}
