package com.syntona.dataflow.editor

import androidx.compose.ui.geometry.Offset
import com.syntona.dataflow.modules.MessageTrack
import com.syntona.dataflow.modules.MidiTrack
import com.syntona.dataflow.modules.PatchModule
import com.syntona.dataflow.modules.PatchTrack
import com.syntona.dataflow.modules.TimelineModule
import com.syntona.dataflow.modules.TrackType
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MdiWindowLifecycleTest {

    @AfterTest
    fun clearDocuments() {
        FileState.documents.toList().forEach { FileState.removeDocument(it) }
        FileState.clearPendingAction()
    }

    private fun openDocument(mdi: MdiState, name: String = "root"): Pair<DocumentState, MdiWindowInfo> {
        val rootPatch = PatchModule(name)
        val doc = DocumentState(rootPatch).also { FileState.addDocument(it) }
        val rootWin = MdiWindowInfo(
            id = rootPatch,
            title = doc.displayName,
            closable = FileState.documents.size > 1,
            graphState = rootPatch.graphState,
            content = {}
        )
        mdi.open(rootWin)
        return doc to rootWin
    }

    @Test
    fun deletingTimelineClosesMessageMidiAndPatchTrackWindowsIncludingNestedSubpatches() {
        val mdi = MdiState()
        val (doc, _) = openDocument(mdi)
        val rootGs = doc.rootPatch.graphState

        val timeline = TimelineModule()
        rootGs.addModule(timeline, Offset.Zero)

        val msgTrack = timeline.addTrack(TrackType.MESSAGE) as MessageTrack
        val msgSec = msgTrack.addSection(0.0, 2.0)!!
        val midiTrack = timeline.addTrack(TrackType.MIDI) as MidiTrack
        val midiSec = midiTrack.addSection(0.0, 2.0)!!
        val patchTrack = timeline.addTrack(TrackType.PATCH) as PatchTrack
        val nestedPatch = PatchModule("nested")
        patchTrack.patch.graphState.addModule(nestedPatch, Offset.Zero)

        mdi.open(MdiWindowInfo(id = msgSec, title = "msg", graphState = null, ownerModule = timeline, ownerDocument = doc, content = {}))
        mdi.open(MdiWindowInfo(id = midiSec, title = "midi", graphState = rootGs, ownerModule = timeline, ownerDocument = doc, content = {}))
        mdi.open(MdiWindowInfo(id = patchTrack.patch, title = patchTrack.name, graphState = patchTrack.patch.graphState, ownerModule = timeline, ownerDocument = doc, content = {}))
        mdi.open(MdiWindowInfo(id = nestedPatch, title = nestedPatch.name, graphState = nestedPatch.graphState, content = {}))

        assertEquals(5, mdi.windows.size)

        rootGs.removeModulesDirectly(listOf(timeline))

        assertEquals(1, mdi.windows.size, "Only root window should remain after deleting timeline")
        assertSame(doc.rootPatch, mdi.windows.single().id)
    }

    @Test
    fun closeSubWindowsAndCloseDocumentCloseTimelineSectionWindowsWithoutAffectingOtherDocs() {
        val mdi = MdiState()
        val (docA, _) = openDocument(mdi, "docA")
        val (docB, _) = openDocument(mdi, "docB")

        val tlA = TimelineModule()
        docA.rootPatch.graphState.addModule(tlA, Offset.Zero)
        val msgTrackA = tlA.addTrack(TrackType.MESSAGE) as MessageTrack
        val msgSecA = msgTrackA.addSection(0.0, 2.0)!!

        val tlB = TimelineModule()
        docB.rootPatch.graphState.addModule(tlB, Offset.Zero)
        val msgTrackB = tlB.addTrack(TrackType.MESSAGE) as MessageTrack
        val msgSecB = msgTrackB.addSection(0.0, 2.0)!!

        mdi.open(MdiWindowInfo(id = msgSecA, title = "msgA", graphState = null, ownerModule = tlA, ownerDocument = docA, content = {}))
        mdi.open(MdiWindowInfo(id = msgSecB, title = "msgB", graphState = null, ownerModule = tlB, ownerDocument = docB, content = {}))

        mdi.closeSubWindows(docA)
        assertFalse(mdi.windows.any { it.id === msgSecA }, "closeSubWindows(docA) must close docA's graphState=null section window")
        assertTrue(mdi.windows.any { it.id === msgSecB }, "closeSubWindows(docA) must not touch docB's windows")

        // Close docB's root window
        mdi.close(docB.rootPatch)
        assertFalse(mdi.windows.any { it.id === docB.rootPatch })
        assertFalse(mdi.windows.any { it.id === msgSecB }, "Closing docB must close docB's Timeline section windows")
        assertTrue(mdi.windows.any { it.id === docA.rootPatch })
    }

    @Test
    fun closeWindowsForTrackClosesOnlyTargetTracksWindows() {
        val mdi = MdiState()
        val (doc, _) = openDocument(mdi)
        val rootGs = doc.rootPatch.graphState

        val timeline = TimelineModule()
        rootGs.addModule(timeline, Offset.Zero)

        val msgTrack1 = timeline.addTrack(TrackType.MESSAGE) as MessageTrack
        val msgSec1 = msgTrack1.addSection(0.0, 2.0)!!
        val msgTrack2 = timeline.addTrack(TrackType.MESSAGE) as MessageTrack
        val msgSec2 = msgTrack2.addSection(0.0, 2.0)!!
        val patchTrack = timeline.addTrack(TrackType.PATCH) as PatchTrack

        mdi.open(MdiWindowInfo(id = msgSec1, title = "m1", graphState = null, ownerModule = timeline, ownerDocument = doc, content = {}))
        mdi.open(MdiWindowInfo(id = msgSec2, title = "m2", graphState = null, ownerModule = timeline, ownerDocument = doc, content = {}))
        mdi.open(MdiWindowInfo(id = patchTrack.patch, title = patchTrack.name, graphState = patchTrack.patch.graphState, ownerModule = timeline, ownerDocument = doc, content = {}))

        mdi.closeWindowsForTrack(msgTrack1)
        assertFalse(mdi.windows.any { it.id === msgSec1 })
        assertTrue(mdi.windows.any { it.id === msgSec2 })
        assertTrue(mdi.windows.any { it.id === patchTrack.patch })

        mdi.closeWindowsForTrack(patchTrack)
        assertFalse(mdi.windows.any { it.id === patchTrack.patch })
        assertTrue(mdi.windows.any { it.id === msgSec2 })
    }

    @Test
    fun deletingSelectedSectionClosesItsWindow() {
        val mdi = MdiState()
        val (doc, _) = openDocument(mdi)
        val rootGs = doc.rootPatch.graphState

        val timeline = TimelineModule()
        rootGs.addModule(timeline, Offset.Zero)
        val msgTrack = timeline.addTrack(TrackType.MESSAGE) as MessageTrack
        val sec = msgTrack.addSection(0.0, 2.0)!!

        mdi.open(MdiWindowInfo(id = sec, title = "sec", graphState = null, ownerModule = timeline, ownerDocument = doc, content = {}))
        assertTrue(mdi.windows.any { it.id === sec })

        rootGs.selectTrackSection(timeline, msgTrack, sec)
        rootGs.deleteSelected()

        assertFalse(mdi.windows.any { it.id === sec }, "Deleting selected section must close its window")
        assertTrue(msgTrack.sections.isEmpty())
    }

    @Test
    fun documentForResolvesPatchTrackAndNestedSubpatches() {
        val mdi = MdiState()
        val (doc, _) = openDocument(mdi)
        val timeline = TimelineModule()
        doc.rootPatch.graphState.addModule(timeline, Offset.Zero)

        val patchTrack = timeline.addTrack(TrackType.PATCH) as PatchTrack
        val nested = PatchModule("nested")
        patchTrack.patch.graphState.addModule(nested, Offset.Zero)

        assertSame(doc, FileState.documentFor(patchTrack.patch.graphState))
        assertSame(doc, FileState.documentFor(nested.graphState))
        assertNull(FileState.documentFor(null))
    }

    @Test
    fun syncDocumentWindowTitleUpdatesOnSaveAndNew() {
        val mdi = MdiState()
        val (doc, rootWin) = openDocument(mdi)

        assertEquals("root", rootWin.title)

        doc.markSaved("/tmp/my_patch.sntn")
        mdi.syncDocumentWindowTitle(doc)
        assertEquals("my_patch.sntn", doc.rootPatch.name)
        assertEquals("my_patch.sntn - /tmp/my_patch.sntn", rootWin.title)

        doc.markSaved("examples/drum.json")
        mdi.syncDocumentWindowTitle(doc)
        assertEquals("drum", rootWin.title)

        doc.markNew()
        mdi.syncDocumentWindowTitle(doc)
        assertEquals("root", rootWin.title)
    }

    @Test
    fun timelineMidiSectionWindowRoutesDeleteToEditActionHandler() {
        val mdi = MdiState()
        val (doc, _) = openDocument(mdi)
        val rootGs = doc.rootPatch.graphState

        val timeline = TimelineModule()
        rootGs.addModule(timeline, Offset.Zero)
        val midiTrack = timeline.addTrack(TrackType.MIDI) as MidiTrack
        val midiSec = midiTrack.addSection(0.0, 4.0)!!
        rootGs.selectModule(timeline)

        val secWindow = MdiWindowInfo(
            id = midiSec,
            title = "MIDI Sec",
            graphState = rootGs,
            ownerModule = timeline,
            ownerDocument = doc,
            content = {}
        )
        mdi.open(secWindow)

        var pianoRollDeleted = false
        val lookup = mdi.windows.find { it.id == midiSec }
        lookup?.editHandler = object : EditActionHandler {
            override fun canCopy() = false
            override fun canPaste() = false
            override fun canDelete() = true
            override fun cut() {}
            override fun copy() {}
            override fun paste() {}
            override fun delete() {
                pianoRollDeleted = true
            }
        }

        val handler = mdi.activeEditHandler
        assertTrue(handler != null && handler.canDelete())
        handler.delete()

        assertTrue(pianoRollDeleted, "Delete must route to the PianoRoll EditActionHandler")
        assertTrue(timeline in rootGs.modules, "Parent TimelineModule must NOT be deleted")
    }
}
