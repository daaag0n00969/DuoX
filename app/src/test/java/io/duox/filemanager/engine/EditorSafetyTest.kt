package io.duox.filemanager.engine

import com.google.common.truth.Truth.assertThat
import io.duox.filemanager.viewmodel.EditorViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class EditorSafetyTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun textTypedWhileSaveRunsRemainsUnsaved() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val file = tmp.newFile().apply { writeText("original") }
            val vm = EditorViewModel(LocalFileEngine(), dispatcher)
            vm.load(file.absolutePath)
            advanceUntilIdle()
            vm.onContentChange("first")
            vm.save()
            vm.onContentChange("second")
            advanceUntilIdle()
            assertThat(file.readText()).isEqualTo("first")
            assertThat(vm.state.value.content).isEqualTo("second")
            assertThat(vm.state.value.dirty).isTrue()
            vm.save()
            advanceUntilIdle()
            assertThat(file.readText()).isEqualTo("second")
            assertThat(vm.state.value.dirty).isFalse()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun externalChangeIsNotOverwrittenAndDraftIsRetained() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val file = tmp.newFile().apply { writeText("original") }
            val vm = EditorViewModel(LocalFileEngine(), dispatcher)
            vm.load(file.absolutePath)
            advanceUntilIdle()
            vm.onContentChange("draft")
            file.writeText("external")
            vm.save()
            advanceUntilIdle()
            assertThat(file.readText()).isEqualTo("external")
            assertThat(vm.state.value.content).isEqualTo("draft")
            assertThat(vm.state.value.error).isEqualTo("changed")
            assertThat(vm.state.value.dirty).isTrue()
        } finally { Dispatchers.resetMain() }
    }

    @Test fun cloudOrArchivePreviewIsReadOnly() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val file = tmp.newFile().apply { writeText("cached") }
            val vm = EditorViewModel(LocalFileEngine(), dispatcher)
            vm.load(file.absolutePath, readOnly = true)
            advanceUntilIdle()
            vm.onContentChange("draft")
            vm.save()
            advanceUntilIdle()
            assertThat(file.readText()).isEqualTo("cached")
            assertThat(vm.state.value.content).isEqualTo("cached")
            assertThat(vm.state.value.readOnly).isTrue()
        } finally { Dispatchers.resetMain() }
    }
}
