package app.john.clinical

import app.john.clinical.model.*
import app.john.clinical.data.*
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayOutputStream

class AgendaTest {
    private val c = ClinicalChallenge("c","a","Виклик",Horizon.HOUR,0,1,1)
    private val task = ClinicalAction("x","c","Перевірити",1)
    private val data = Workspace(cases=listOf(ClinicalCase("a","Ліра",""),ClinicalCase("b","Б","")),
        challenges=listOf(c),actions=listOf(task))
    private fun reject(block: () -> Unit) = assertThrows(IllegalArgumentException::class.java) { block() }
    private fun export(w: Workspace) = ByteArrayOutputStream().use { WorkspaceBackup.write(w,it); it.toString("UTF-8") }

    @Test fun oneReminderForDelayedBatchAndNoneAfterCancellation() {
        val armed = setOf(10L,20L,50L)
        val batch = reminderBatch(armed,armed,30)
        assertTrue(batch.notify)
        assertEquals(setOf(50L),batch.future)
        assertFalse(reminderBatch(armed,batch.future,31).notify)
        assertFalse(reminderBatch(setOf(60L),armed,30).notify)
        assertFalse(reminderBatch(armed,emptySet(),30).notify)
        assertTrue(reminderBatch(armed,armed,10).notify)
    }

    @Test fun relativeAndBoundary() {
        assertEquals(86_460_000L,afterMinutes(86_340_000,2))
        reject { afterMinutes(0,0) }
        reject { afterMinutes(Long.MAX_VALUE,1) }
        val planned = data.scheduleReview("a",null,100,null,now=1)
            .scheduleReview("b",null,200,null,now=2)
        assertFalse(planned.agenda(99).any { it.due(99) })
        assertEquals(1,planned.agenda(100).count { it.due(100) })
        assertEquals(2,planned.agenda(201).count { it.due(201) })
        assertEquals(1,planned.agenda(201,"b").size)
        assertTrue(planned.archiveCase("b",202).agenda(202,"b").isEmpty())
        assertTrue(planned.archiveCase("b",202).restoreCase("b").agenda(203,"b").single().due(203))
    }

    @Test fun reviewIsExplicitAndStaleCommandsFail() {
        val planned = data.scheduleReview("a","c",10,null,now=1)
        val moved = planned.scheduleReview("a","c",20,10,now=11)
        assertTrue(moved.checkpointReviews.isEmpty())
        val done = moved.scheduleReview("a","c",40,20,true,21)
        assertEquals(CheckpointReview("a","c",20,21,40),done.checkpointReviews.single())
        reject { done.scheduleReview("a","c",40,20,true,21) }
        reject { done.scheduleReview("b","c",100,40,true,22) }
        reject { done.scheduleReview("a","c",20,40,true,22) }
        val final = done.scheduleReview("a","c",null,40,true,41)
        assertEquals(2,final.checkpointReviews.size)
        assertEquals(listOf(AgendaKind.ACTION),final.agenda(41).map { it.kind })
        assertTrue(final.deleteChallenge("c").checkpointReviews.isEmpty())
    }

    @Test fun conditionOrTimeDoesNotHideReview() {
        val deferred = data.editChallenge("c",1) { it.copy(returnWhen="Надійшло повідомлення",reviewAt=50,deferredUntil=100) }
        assertTrue(deferred.challenges.single().isDeferred(99))
        assertFalse(deferred.challenges.single().isDeferred(100))
        assertEquals(AgendaKind.REVIEW,deferred.agenda(60).first().kind)
        assertFalse(deferred.agenda(60).any { it.action != null })
        assertTrue(deferred.agenda(100).any { it.action == task })
        val manual = deferred.editChallenge("c",2) { it.copy(deferredUntil=null) }
        assertTrue(manual.challenges.single().isDeferred(9999))
        val urgent = manual.editChallenge("c",3) { it.copy(immediate=true) }
        assertNull(urgent.challenges.single().returnWhen)
        assertEquals(task,urgent.agenda(100).first().action)
        val closed = manual.editChallenge("c",4) { it.copy(status=Status.DONE) }
        assertTrue(closed.agenda(100).isEmpty())
        val reopened = closed.editChallenge("c",5) { it.copy(status=Status.PENDING) }
        assertEquals(listOf(AgendaKind.ACTION),reopened.agenda(100).map { it.kind })
    }

    @Test fun effectTracksActualTimeIndependently() {
        val next = data.expectEffect("a","x",null,"Зміна",1,10).register(task,now=200,occurredAt=100)
            .editChallenge("c",201) { it.copy(status=Status.DONE) }
        val event = next.domain.executions.single()
        assertEquals(60100L,next.agenda(210).single().at)
        assertNull(next.correct(event,null,now=250).agenda(300).single().at)
        assertTrue(next.correct(event,void=true,now=250).agenda(300).isEmpty())
        val review = next.assessEffect(next.domain.effects.single(),EffectVerdict.MET,"зафіксовано",emptyList(),300)
        assertTrue(review.agenda(300).isEmpty())
        assertTrue(data.cancelPlan(task,100).agenda(110).none { it.action != null })
    }

    @Test fun backupCompatibility() {
        val old = export(data).replace("\"version\":11","\"version\":8")
            .replace("\"checkpointReviews\":[],","").replace(",\"returnWhen\":null","")
            .replace(",\"reviewAt\":null","")
        assertEquals(data,WorkspaceBackup.read(old.byteInputStream()))
        val next = data.scheduleReview("a",null,20,null,now=10)
            .scheduleReview("a",null,50,20,true,22).editChallenge("c",24) { it.copy(returnWhen="Результат") }
        assertEquals(next,WorkspaceBackup.read(export(next).byteInputStream()))
        assertEquals(next,WorkspaceCodec.decode(WorkspaceCodec.encode(next)))
        reject { WorkspaceBackup.read(export(next).replace("\"version\":11","\"version\":8").byteInputStream()) }
    }
}
