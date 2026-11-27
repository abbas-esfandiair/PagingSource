package ir.ahe.abbas.windowpaging.core.engine

import ir.ahe.abbas.windowpaging.core.model.ItemAdapter
import ir.ahe.abbas.windowpaging.core.model.WindowConfig
import ir.ahe.abbas.windowpaging.core.port.LocalWindowReader
import ir.ahe.abbas.windowpaging.core.port.LocalWindowStore
import ir.ahe.abbas.windowpaging.core.port.LocalWindowWriter
import ir.ahe.abbas.windowpaging.core.port.RemoteWindowFetcher
import ir.ahe.abbas.windowpaging.core.port.WindowDiagnostics
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/**
 * Factory creating properly wired [WindowPagingEngine] instances without exposing internal
 * coordination details.
 */
object WindowPagingEngineFactory {

    fun <Item, K : Comparable<K>, O : Comparable<O>> create(
        scope: CoroutineScope,
        config: WindowConfig,
        adapter: ItemAdapter<Item, K, O>,
        localStore: LocalWindowStore<Item, K, O>,
        remoteFetcher: RemoteWindowFetcher<Item, K, O>,
        diagnostics: WindowDiagnostics<K, O> = WindowDiagnostics.noOp(),
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): WindowPagingEngine<Item, K, O> = WindowPagingEngine(
        scope = scope,
        config = config,
        adapter = adapter,
        localReader = localStore,
        localWriter = localStore,
        remoteFetcher = remoteFetcher,
        diagnostics = diagnostics,
        ioDispatcher = ioDispatcher,
    )

    fun <Item, K : Comparable<K>, O : Comparable<O>> create(
        scope: CoroutineScope,
        config: WindowConfig,
        adapter: ItemAdapter<Item, K, O>,
        localReader: LocalWindowReader<Item, K, O>,
        localWriter: LocalWindowWriter<Item, K, O>,
        remoteFetcher: RemoteWindowFetcher<Item, K, O>,
        diagnostics: WindowDiagnostics<K, O> = WindowDiagnostics.noOp(),
        ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    ): WindowPagingEngine<Item, K, O> = WindowPagingEngine(
        scope = scope,
        config = config,
        adapter = adapter,
        localReader = localReader,
        localWriter = localWriter,
        remoteFetcher = remoteFetcher,
        diagnostics = diagnostics,
        ioDispatcher = ioDispatcher,
    )
}
