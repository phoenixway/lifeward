package app.john.clinical

import app.john.clinical.data.*
import app.john.clinical.model.*
import java.io.ByteArrayOutputStream
import org.junit.Assert.*
import org.junit.Test

class EffectReviewTest {
    private val p = Parameter("X", ValueKind.DECIMAL)
    private val action = ClinicalAction("m","c","Захід",0)
    private val base = Workspace(
        cases = listOf(ClinicalCase("a","Ліра",""),ClinicalCase("b","Б","")),
        challenges = listOf(ClinicalChallenge("c","a","Виклик",Horizon.HOUR,0,1,1)),
        actions = listOf(action), catalog = ParameterCatalog().save(p))
    private val planned = base.expectEffect("a","m",null,"Зміна X",10,50)
    private val done = planned.register(action, now=200, occurredAt=100)
    private val event = done.domain.executions.single()
    private val plan = done.domain.effects.single()
    private fun input(caseId: String) = ObservationDraft(caseId,listOf(p.version),
        ObservationContext(300),mapOf(p.version+"/"+p.version to FieldInput("~1.2")))
    private val observed = done.record(input("a"),400)
    private val session = observed.observations.sessions.single()
    private val assessed = observed.assessEffect(plan,EffectVerdict.PARTIAL,"тест",listOf(session.id),500)
    private fun reject(block: () -> Unit) = assertThrows(IllegalArgumentException::class.java) { block() }
    private fun export(w: Workspace) = ByteArrayOutputStream().use {
        WorkspaceBackup.write(w,it)
        it.toString("UTF-8")
    }

    @Test fun dueFromActualTimeAndNoImplicitRebinding() {
        assertEquals(event.id,plan.executionId)
        assertEquals(600100L,plan.due(event))
        assertEquals(600150L,plan.due(done.correct(event,150,now=210).domain.executions.single()))
        assertNull(plan.due(done.correct(event,null,now=210).domain.executions.single()))
        val reopened = done.reopen(done.actions.single()).expectEffect("a","m",null,"Ще раз",null,300)
        val twice = reopened.register(reopened.actions.single(),now=400)
        assertEquals(twice.domain.executions.map { it.id },twice.domain.effects.map { it.executionId })
        assertEquals(event.id,twice.expectEffect("a","m",event.id,"Ретроспективно",5,450).domain.effects.last().executionId)
    }

    @Test fun correctionsDoNotRewriteEvidence() {
        val reviewed = assessed.domain.effects.single()
        assertFalse(reviewed.pending(assessed,event))
        val corrected = assessed.record(session.correctDraft().copy(reason="час",context=ObservationContext(320)),600)
        assertTrue(reviewed.changed(corrected,event))
        assertTrue(reviewed.pending(corrected,event))
        assertEquals(300L,corrected.observations.index.revisions.getValue(session.id).history.first().context.observedAt)
        reject { corrected.assessEffect(reviewed,EffectVerdict.MET,"",listOf(session.id),700) }
        val updated = corrected.assessEffect(reviewed,EffectVerdict.UNCERTAIN,"Уточнити",emptyList(),700)
        assertEquals(2,updated.domain.effects.single().history.size)
        assertTrue(updated.domain.effects.single().pending(updated,event))
        assertTrue(reviewed.changed(assessed,event.copy(occurredAt=125)))
        assertTrue(CaseTrends(updated,"a").events.any { it.assessment && it.at==500L && !it.execution })
        assertEquals(updated,WorkspaceBackup.read(export(updated).byteInputStream()))
    }

    @Test fun invalidReferencesAndRepeatedSubmissions() {
        reject { base.expectEffect("b","m",null,"X",1) }
        reject { base.expectEffect("a","m",null,"X",0) }
        reject { planned.assessEffect(planned.domain.effects.single(),EffectVerdict.MET,"X",emptyList()) }
        reject { assessed.assessEffect(plan,EffectVerdict.MET,"X",emptyList()) }
        reject { observed.assessEffect(plan,EffectVerdict.MET,"",emptyList()) }
        val other = observed.record(input("b"),400)
        val foreign = other.observations.sessions.last().id
        reject { other.assessEffect(plan,EffectVerdict.MET,"",listOf(foreign)) }
        reject { other.assessEffect(plan,EffectVerdict.MET,"",listOf(session.id,session.id)) }
        val voided = observed.record(session.correctDraft(),500,void=true)
        reject { voided.assessEffect(plan,EffectVerdict.MET,"",listOf(session.id)) }
        reject { export(assessed.copy(observations=ObservationBook())) }
    }

    @Test fun cancellationDeletionAndVoid() {
        val cancelled = planned.cancelPlan(action,60)
        val again = cancelled.reopen(cancelled.actions.single()).register(action,now=100)
        assertNull(again.domain.effects.single().executionId)
        assertFalse(again.domain.effects.single().pending(again,null))
        val invalid = assessed.correct(event,void=true,now=900)
        assertFalse(invalid.domain.effects.single().pending(invalid,invalid.domain.executions.single()))
        assertFalse(CaseTrends(invalid,"a").events.any { it.assessment })
        assertTrue(assessed.deleteAction("m").domain.effects.isEmpty())
        assertTrue(assessed.deleteChallenge("c").domain.effects.isEmpty())
        assertEquals(1,assessed.deleteAction("m").observations.sessions.size)
    }

    @Test fun oldAndNewFormats() {
        val old = export(base).replace("\"version\":10","\"version\":7").replace(",\"effects\":[]","")
        assertFalse("\"effects\"" in old)
        assertEquals(base,WorkspaceBackup.read(old.byteInputStream()))
        val payload = WorkspaceCodec.encode(base).replace(",\"effects\":[]","")
        assertEquals(base,WorkspaceCodec.decode(payload))
        val encoded = export(assessed)
        reject { WorkspaceBackup.read(encoded.replace("\"version\":10","\"version\":7").byteInputStream()) }
        assertEquals(assessed, WorkspaceBackup.read(encoded.byteInputStream()))
        val snapshot = assessed.copy(observations=ObservationBook())
        val restored = WorkspaceCodec.decode(WorkspaceCodec.encode(snapshot)).copy(observations=assessed.observations)
        restored.validateObservations()
        assertEquals(assessed,restored)
    }
}
