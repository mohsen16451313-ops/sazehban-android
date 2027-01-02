package ir.sazehban.app.creative

/**
 * Versioned, thread-safe registry for independently deployable engine adapters.
 * The registry stores adapters already present in the application; it does not
 * download or execute arbitrary code.
 */
data class CreativeEngineDescriptor(
    val engineId: String,
    val engineVersion: String,
    val contractVersion: Int = 1,
    val revision: Long = 1L,
    val capabilities: Set<String> = emptySet(),
    val priority: Int = 100,
    val enabled: Boolean = true,
    val executionMode: CreativeEngineExecutionMode = CreativeEngineExecutionMode.LOCAL
) {
    fun validate() {
        require(engineId.matches(Regex("[A-Za-z0-9._:-]{1,128}"))) { "شناسه موتور معتبر نیست." }
        require(engineVersion.matches(Regex("[A-Za-z0-9.+_-]{1,64}"))) { "نسخه موتور معتبر نیست." }
        require(contractVersion in 1..32)
        require(revision > 0L)
        require(capabilities.size <= 64 && capabilities.all {
            it.matches(Regex("[A-Za-z0-9._:-]{1,96}"))
        }) { "قابلیت موتور معتبر نیست." }
        require(priority in 0..10_000)
    }
}

enum class CreativeEngineExecutionMode { LOCAL, REMOTE, HYBRID }

data class CreativeRegisteredEngine(
    val descriptor: CreativeEngineDescriptor,
    val engine: CreativeTaskEngine
)

/**
 * Registration and replacement are atomic. A replacement must advance the
 * revision and keep the same contract version, so existing workflow plans
 * remain compatible while new executions can use the upgraded adapter.
 */
class CreativeEngineRegistry {
    private val lock = Any()
    private val engines = linkedMapOf<String, CreativeRegisteredEngine>()

    fun register(engine: CreativeTaskEngine, descriptor: CreativeEngineDescriptor) {
        descriptor.validate()
        require(engine.engineId == descriptor.engineId) { "شناسه موتور و manifest یکسان نیست." }
        synchronized(lock) {
            require(!engines.containsKey(descriptor.engineId)) { "موتور قبلاً ثبت شده است." }
            engines[descriptor.engineId] = CreativeRegisteredEngine(descriptor, engine)
        }
    }

    fun replace(engine: CreativeTaskEngine, descriptor: CreativeEngineDescriptor) {
        descriptor.validate()
        require(engine.engineId == descriptor.engineId) { "شناسه موتور و manifest یکسان نیست." }
        synchronized(lock) {
            val current = engines[descriptor.engineId]
                ?: throw IllegalArgumentException("موتور برای جایگزینی ثبت نشده است.")
            require(descriptor.contractVersion == current.descriptor.contractVersion) {
                "تغییر قرارداد موتور نیازمند مهاجرت نسخه‌دار است."
            }
            require(descriptor.revision > current.descriptor.revision) {
                "نسخه جایگزین باید revision بالاتری داشته باشد."
            }
            engines[descriptor.engineId] = CreativeRegisteredEngine(descriptor, engine)
        }
    }

    fun unregister(engineId: String, expectedRevision: Long? = null): Boolean = synchronized(lock) {
        val current = engines[engineId] ?: return@synchronized false
        if (expectedRevision != null && current.descriptor.revision != expectedRevision) return@synchronized false
        engines.remove(engineId)
        true
    }

    fun setEnabled(engineId: String, enabled: Boolean): Boolean = synchronized(lock) {
        val current = engines[engineId] ?: return@synchronized false
        engines[engineId] = current.copy(descriptor = current.descriptor.copy(enabled = enabled))
        true
    }

    fun resolve(engineId: String): CreativeTaskEngine? = synchronized(lock) {
        engines[engineId]?.takeIf { it.descriptor.enabled }?.engine
    }

    fun candidates(capability: String): List<CreativeRegisteredEngine> = synchronized(lock) {
        engines.values
            .filter { it.descriptor.enabled && capability in it.descriptor.capabilities }
            .sortedWith(compareBy<CreativeRegisteredEngine> { it.descriptor.priority }
                .thenBy { it.descriptor.engineId })
    }

    fun snapshot(): List<CreativeEngineDescriptor> = synchronized(lock) {
        engines.values.map { it.descriptor }.sortedBy { it.engineId }
    }

    companion object {
        fun from(engines: List<CreativeTaskEngine>): CreativeEngineRegistry {
            val registry = CreativeEngineRegistry()
            engines.forEach { engine ->
                registry.register(engine, CreativeEngineDescriptor(
                    engineId = engine.engineId,
                    engineVersion = "1.0.0"
                ))
            }
            return registry
        }
    }
}
