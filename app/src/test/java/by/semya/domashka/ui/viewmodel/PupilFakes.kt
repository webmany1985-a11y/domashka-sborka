package by.semya.domashka.ui.viewmodel

import by.semya.domashka.core.pupil.Pupil
import by.semya.domashka.core.pupil.PupilSecrets
import by.semya.domashka.core.pupil.PupilStore
import by.semya.domashka.core.pupil.PupilStoreException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Ученики в памяти: те же правила, что у FilePupilStore (последнего не удалить, пустое имя нельзя). */
class FakePupilStore(vararg initial: Pupil = arrayOf(Pupil("1", "Иван"), Pupil("2", "Анна"))) : PupilStore {
    private val list = MutableStateFlow(initial.toList())
    private val current = MutableStateFlow(initial.first())
    override val pupils: StateFlow<List<Pupil>> = list
    override val selected: StateFlow<Pupil> = current
    private var counter = 100

    override suspend fun add(name: String, className: String, schoolsLogin: String): Pupil {
        if (name.isBlank()) throw PupilStoreException("Впишите имя ученика")
        val p = Pupil("n${++counter}", name.trim(), className, schoolsLogin)
        list.value = list.value + p
        return p
    }

    override suspend fun update(pupil: Pupil) {
        list.value = list.value.map { if (it.id == pupil.id) pupil else it }
        if (current.value.id == pupil.id) current.value = pupil
    }

    override suspend fun remove(id: String) {
        if (list.value.size == 1) throw PupilStoreException("Нельзя удалить единственного ученика")
        list.value = list.value.filter { it.id != id }
        if (current.value.id == id) current.value = list.value.first()
    }

    override suspend fun select(id: String) {
        list.value.firstOrNull { it.id == id }?.let { current.value = it }
    }
}

class FakePupilSecrets : PupilSecrets {
    val passwords = mutableMapOf<String, String>()
    val tokens = mutableMapOf<String, String>()
    var failSave = false

    override fun schoolsPassword(pupilId: String): String? = passwords[pupilId]

    override fun saveSchoolsPassword(pupilId: String, value: String?): Boolean {
        if (failSave) return false
        if (value.isNullOrEmpty()) passwords.remove(pupilId) else passwords[pupilId] = value
        return true
    }

    override fun schoolsToken(pupilId: String): String? = tokens[pupilId]

    override fun saveSchoolsToken(pupilId: String, value: String?): Boolean {
        if (value.isNullOrEmpty()) tokens.remove(pupilId) else tokens[pupilId] = value
        return true
    }
}
