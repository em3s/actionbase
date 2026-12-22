package legacy

import com.kakao.actionbase.engine.log.Log
import com.kakao.actionbase.engine.log.LogProvider
import com.kakao.actionbase.engine.log.Record
import reactor.core.publisher.Mono

class MemoryLog : Log {
    val records = mutableListOf<Record>()

    override fun append(records: List<Record>): Mono<Void> = Mono.fromRunnable { synchronized(this.records) { this.records += records } }
}

class MemoryLogProvider : LogProvider {
    override val type = "memory"

    override fun open(options: Map<String, String>): Log = MemoryLog()
}
