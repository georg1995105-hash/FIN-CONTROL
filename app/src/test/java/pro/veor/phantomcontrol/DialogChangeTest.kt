package pro.veor.phantomcontrol

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class DialogChangeTest {
    @Test fun metadataRetriesKeepIdentityAndChangedIntentGetsNewIdentity() {
        val instance=UUID.randomUUID().toString()
        val root=UUID.randomUUID().toString()
        val dialog=DialogSummary(root,"Диалог",0,10.0,root,1,"succeeded")
        val first=dialogChangeId(instance,dialog,"rename","Новое имя")
        assertEquals(first,dialogChangeId(instance,dialog,"rename","Новое имя"))
        assertNotEquals(first,dialogChangeId(instance,dialog.copy(revision=1),"rename","Новое имя"))
        assertNotEquals(first,dialogChangeId(UUID.randomUUID().toString(),dialog,"rename","Новое имя"))
        assertNotEquals(first,dialogChangeId(instance,dialog,"archive",null))
        assertNotEquals(first,dialogChangeId(instance,dialog,"rename","Другое имя"))
    }
}
