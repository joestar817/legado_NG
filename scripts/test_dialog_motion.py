import unittest

from check_dialog_motion import violations


class DialogMotionTest(unittest.TestCase):
    def test_viewport_does_not_subscribe_to_its_own_measurement(self):
        source = """Modifier.ngStableDialogViewport(page, cap) { _, _ ->
    val info = state.layoutInfo
    if (info.totalItemsCount == 0) null else limit
}"""
        self.assertEqual(next(violations(source)).line, 2)
        fixed = source.replace("state.layoutInfo", "Snapshot.withoutReadObservation { state.layoutInfo }")
        self.assertFalse(list(violations(fixed)))
        self.assertFalse(list(violations("drawWithContent { val info = state.layoutInfo }")))

    def test_loading_list_needs_real_items_and_stable_window(self):
        source = """NgActionDialogWindow(onDismiss = close) {
    NgChoiceDialogList(maxRows = 5) {
        if (loading) item { CircularProgressIndicator() } else items(data) { Row() }
    }
}"""
        self.assertEqual([issue.line for issue in violations(source)], [1, 2])
        fixed = source.replace("close)", "close, stableCenter = true)").replace(
            "maxRows = 5", "maxRows = 5, itemsReady = !loading")
        self.assertFalse(list(violations(fixed)))

    def test_loading_branches_exclude_row_progress_and_unrelated_actions(self):
        loading = """NgActionDialogWindow(onDismiss = close) {
    if (ready == null) { Row { CircularProgressIndicator() } }
    else { NgChoiceDialogList(maxRows = 6) { items(data) { Row() } } }
}"""
        self.assertEqual([v.line for v in violations(loading)], [1])
        self.assertTrue(list(violations(
            "NgChoiceDialogList(maxRows = 5) { when { loading -> item { CircularProgressIndicator() } } }")))
        rows = """NgActionDialogWindow(close) {
    NgChoiceDialogList(maxRows = 5) { items(data) { row -> if (row.busy) CircularProgressIndicator() } }
    if (saving) CircularProgressIndicator()
}"""
        self.assertFalse(list(violations(rows)))

    def test_fragment_with_callback_checks_both_sides_of_the_pair(self):
        source = """class ImportRssSourceDialog() : DialogFragment(), CodeDialog.Callback {
    fun onStart() { applyNgStablePanelWindow() }
    fun display() { setNgStablePanelContent(view) { ImportRssSourcePanel() } }
}"""
        self.assertFalse(list(violations(source)))
        for broken in (source.replace("applyNgStablePanelWindow", "applyNgDialogWindow"),
                       source.replace("setNgStablePanelContent(view)", "view.setContent")):
            self.assertEqual(next(violations(broken)).touched, {2, 3})

    def test_fragment_panel_and_window_must_be_paired(self):
        source = """class Servers : BaseComposeDialogFragment() {
    fun onStart() { applyNgDialogWindow() }
    fun display() { setNgStablePanelContent(view) { NgManagedListDialogContent() } }
}
class Other : DialogFragment() { fun onStart() { applyNgStablePanelWindow() } }"""
        self.assertEqual(next(violations(source)).touched, {2, 3})
        self.assertTrue(list(violations(source.replace("setNgStablePanelContent", "setNgPanelContent"))))
        self.assertFalse(list(violations(source.replace("applyNgDialogWindow", "applyNgStablePanelWindow"))))

    def test_reader_dialog_follows_group_picker_and_reports_one_change(self):
        source = """fun open() = showReadComposeDialog(
    context = activity,
) { dismiss -> TrialContent() }
fun TrialContent() {
    NgDialogPanel(title = title) { GroupPicker() }
}
fun GroupPicker() {
    AnimatedVisibility(
        visible = expanded,
        enter = expandVertically() + fadeIn(),
        exit = shrinkVertically() + fadeOut(),
    ) { NgChoiceDialogList() }
}
"""
        issue, = violations(source)
        self.assertEqual(issue.line, 8)
        self.assertTrue({1, 3, 5, 10, 11} <= issue.touched)
        self.assertNotIn(13, issue.touched)

    def test_viewport_must_apply_first_page_in_the_same_measurement(self):
        source = """val page = rememberNgStableDialogViewport(maxWidth)
            Modifier.heightIn(max = page.resolve(limit, cap)).onSizeChanged {
                page.capture(itemEnd)
            }"""
        issue, = violations(source)
        self.assertEqual(issue.line, 2)
        self.assertIn(3, issue.touched)
        self.assertFalse(list(violations(source.replace("page.capture(itemEnd)", "width = it.width"))))
        self.assertTrue(list(violations(source.replace("onSizeChanged", "layout"))))
        self.assertFalse(list(violations(source.replace("heightIn(max = page.resolve(limit, cap)).onSizeChanged",
                                                       "ngStableDialogViewport(page, cap)"))))

    def test_dynamic_content_in_a_centered_dialog(self):
        for content in (
            "AnimatedVisibility(expanded) { Rows() }",
            "AnimatedVisibility(expanded, enter = fadeIn()) { Rows() }",
            "AnimatedContent(mode) { Fields(it) }",
            "Column(Modifier.animateContentSize()) { Fields() }",
            "NgFormExpandableRow(title, value, expanded) { Rows() }",
            "NgExpandableSettingsItem(title, expanded) { Rows() }",
        ):
            with self.subTest(content=content):
                self.assertTrue(list(violations("NgActionDialogWindow(close) { " + content + " }")))

    def test_direct_component_dialog(self):
        source = """fun show() {
            val dialog = ComponentDialog(context)
            dialog.setContentView(ComposeView(context).apply {
                setContent { Column(Modifier.animateContentSize()) {} }
            })
            dialog.applyNgWindow()
        }"""
        self.assertTrue(list(violations(source)))
        self.assertFalse(list(violations(source.replace("applyNgWindow()", "applyNgWindow(height = MATCH_PARENT)"))))

    def test_ordinary_screens_and_non_sizing_transitions(self):
        for source in (
            "NgDialogPanel(title) { if (expanded) Rows() }",
            "NgDialogPanel(title) { Text(\"AnimatedVisibility(fake)\") /* animateContentSize() */ }",
            "NgDialogPanel(title) { AnimatedVisibility(ok, enter = fadeIn(), exit = fadeOut()) {} }",
            "NgDialogPanel(title) { AnimatedVisibility(ok, enter = slideInVertically(), exit = slideOutVertically()) {} }",
            "NgDialogPanel(title) { AnimatedContent(x, transitionSpec = { (fadeIn() togetherWith fadeOut()).using(null) }) {} }",
            "showReadComposeDialog(c, bottomAligned = true) { AnimatedVisibility(ok) {} }",
            "NgActionDialogWindow(close) { NgStablePanelHost(Alignment.Center) { AnimatedVisibility(ok) {} } }",
            "fun Screen() { AnimatedVisibility(ok) {}\n if (edit) NgDialogPanel(title) { Fields() } }",
            "fun Screen() { ModalBottomSheet(close) { NgFormExpandableRow(title) {} } }",
        ):
            with self.subTest(source=source):
                self.assertFalse(list(violations(source)))

    def test_stable_parent_does_not_hide_a_separate_dialog(self):
        for host in ("NgStablePanelHost(Alignment.Center)", "showReadComposeDialog(c, bottomAligned = true)"):
            panel = "NgDialogPanel(title) { AnimatedVisibility(expanded) {} }"
            with self.subTest(host=host):
                self.assertFalse(list(violations(host + " { " + panel + " }")))
                self.assertTrue(list(violations(host + " { NgActionDialogWindow(close) { " + panel + " } }")))


if __name__ == "__main__":
    unittest.main()
