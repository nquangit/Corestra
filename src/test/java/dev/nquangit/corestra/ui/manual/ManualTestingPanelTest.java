package dev.nquangit.corestra.ui.manual;

import burp.api.montoya.MontoyaApi;
import burp.api.montoya.internal.*;
import burp.api.montoya.persistence.*;
import burp.api.montoya.ui.UserInterface;
import burp.api.montoya.ui.editor.*;
import burp.api.montoya.http.message.requests.HttpRequest;
import burp.api.montoya.http.message.responses.HttpResponse;
import dev.nquangit.corestra.access.repository.InMemoryAccessRepository;
import dev.nquangit.corestra.flow.*;
import dev.nquangit.corestra.flow.execution.*;
import dev.nquangit.corestra.http.extract.ExtractionService;
import dev.nquangit.corestra.http.inject.InjectionService;
import dev.nquangit.corestra.integration.*;
import dev.nquangit.corestra.manual.*;
import dev.nquangit.corestra.persistence.*;
import dev.nquangit.corestra.session.*;
import dev.nquangit.corestra.ui.access.AccessUiController;
import dev.nquangit.corestra.ui.flowise.FlowWorkspaceController;
import dev.nquangit.corestra.ui.flowise.FlowEditorLogPanel;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.parallel.ResourceLock;
import javax.swing.*;
import javax.swing.table.DefaultTableModel;
import java.lang.reflect.*;
import java.time.Clock;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static dev.nquangit.corestra.integration.ManualTestMessages.*;
import static org.junit.jupiter.api.Assertions.*;

@ResourceLock("MontoyaObjectFactory")
class ManualTestingPanelTest {
    private MontoyaObjectFactory old;
    @Test void flowChoicesShowNamesOnlyAndDisambiguateDuplicates() throws Exception {
        Method items = ManualTestingPanel.class.getDeclaredMethod("flowItems", List.class); items.setAccessible(true);
        var flows = List.of(new FlowDefinition("uuid-a", "Login", "", true, List.of(), null, null, null),
                new FlowDefinition("uuid-b", "Login", "", true, List.of(), null, null, null));
        assertEquals(List.of("Login #1", "Login #2"), ((List<?>) items.invoke(null, flows)).stream().map(Object::toString).toList());
    }
    private boolean storeFull;
    private String refusedKey;
    private final Map<String,String> saved=new HashMap<>();
    private final Map<String,String> prefs=new HashMap<>();
    private final List<List<byte[]>> comparerCalls=new java.util.concurrent.CopyOnWriteArrayList<>();
    private final AtomicReference<String> edited=new AtomicReference<>("");
    private final AtomicBoolean modified=new AtomicBoolean();
    private final AtomicInteger editorCount=new AtomicInteger(),sends=new AtomicInteger();
    private final AtomicReference<java.util.function.Function<HttpRequest, HttpResponse>> responder = new AtomicReference<>(r -> ManualTestMessages.response("{\"token\":\"value\"}"));
    private FlowWorkspaceController source,manual;
    private ManualTestingPanel panel;
    private final InMemoryAccessRepository accessRepo=new InMemoryAccessRepository();
    private java.util.function.Supplier<ManualTestingPanel> newPanel;
    private FlowRepository manualRepo;
    private Persistence persistence;
    private SessionManager sessionManager;
    @BeforeEach void setup() throws Exception {
        old=ObjectFactoryLocator.FACTORY;ObjectFactoryLocator.FACTORY=factory();
        SwingUtilities.invokeAndWait(()->{
            var data=proxy(PersistedObject.class,(p,m,a)->switch(m.getName()){
                case "getString"->saved.get(a[0]);case "setString"->{if(storeFull||a[0].equals(refusedKey))throw new IllegalStateException("project file is full");saved.put((String)a[0],(String)a[1]);yield null;}
                case "deleteString"->{saved.remove(a[0]);yield null;}case "stringKeys"->Set.copyOf(saved.keySet());default->null;
            });
            var preferences=proxy(burp.api.montoya.persistence.Preferences.class,(p,m,a)->switch(m.getName()){
                case "getString"->prefs.get(a[0]);case "setString"->{prefs.put((String)a[0],(String)a[1]);yield null;}default->null;
            });
            persistence=proxy(Persistence.class,(p,m,a)->switch(m.getName()){case "extensionData"->data;case "preferences"->preferences;default->null;});
            source=new FlowWorkspaceController(new FlowRepository(persistence,new FlowSerializer(),new PersistenceMigrationService()));
            manualRepo=new FlowRepository(persistence,new FlowSerializer(),new PersistenceMigrationService(),"corestra.manual.flows.document");
            var extraction=new ExtractionService();var injection=new InjectionService();var sessions=new SessionProfileRepository();sessions.saveProfile(SessionProfile.general().withEnabled(false));
            var manager=new SessionManager(sessions,source::flows,new FlowEngine(extraction,injection,r->null),extraction,Clock.systemUTC());sessionManager=manager;
            var selector=new SessionSelectionService(manager,SessionSelectionConfig::disabled,(c,o,t)->Optional.empty());
            var transport=new ManualSessionHttpClient(r->{sends.incrementAndGet();return responder.get().apply(r);},manager,selector,injection);
            var engine=new FlowEngine(extraction,injection,transport);var log=new FlowExecutionLog();engine.addExecutionListener(log::record);
            manual=new FlowWorkspaceController(manualRepo,engine);
            var ui=proxy(UserInterface.class,(p,m,a)->switch(m.getName()){
                case "createHttpRequestEditor"->{int index=editorCount.getAndIncrement();AtomicReference<HttpRequest> current=new AtomicReference<>();JPanel component=new JPanel();
                    yield proxy(HttpRequestEditor.class,(q,n,b)->switch(n.getName()){
                        case "uiComponent"->component;
                        case "setRequest"->{current.set((HttpRequest)b[0]);if(index==0){edited.set(b[0].toString());modified.set(false);}yield null;}
                        case "getRequest"->index==0?parse(service("api.test",443,true),edited.get()):current.get();case "isModified"->index==0&&modified.get();
                        case "selection"->Optional.empty();default->value(n.getReturnType());
                    });}
                case "createHttpResponseEditor"->{editorCount.incrementAndGet();JPanel component=new JPanel();AtomicReference<HttpResponse> current=new AtomicReference<>();
                    yield proxy(HttpResponseEditor.class,(q,n,b)->switch(n.getName()){
                        case "uiComponent"->component;case "setResponse"->{current.set((HttpResponse)b[0]);yield null;}case "getResponse"->current.get();case "selection"->Optional.empty();default->value(n.getReturnType());
                    });}
                default->value(m.getReturnType());
            });
            MontoyaApi api=proxy(MontoyaApi.class,(p,m,a)->switch(m.getName()){case "userInterface"->ui;case "persistence"->persistence;default->null;});
            var accessUi=new AccessUiController(accessRepo);
            newPanel=()->new ManualTestingPanel(manual,source,new ManualTestRunner(engine,transport),manager,accessUi,log,api,responses->comparerCalls.add(responses));
            panel=newPanel.get();
            var compare=field("compareView",ManualCompareView.class);compare.worker=Runnable::run;compare.edt=Runnable::run;
        });
    }
    @AfterEach void cleanup() throws Exception {SwingUtilities.invokeAndWait(()->{if(panel!=null)panel.close();});ObjectFactoryLocator.FACTORY=old;}
    private static Object value(Class<?> type){if(type==boolean.class)return false;if(type==int.class)return 0;if(type==long.class)return 0L;return null;}
    private static FlowDefinition validFlow(String id){var t=new StoredRequestTemplate("POST","https","api.test",443,"/one",List.of(),"original");
        return new FlowDefinition(id,id,"",true,List.of(new FlowStep("one","One",true,"",t,List.of(),List.of(),List.of(),FlowStep.StepErrorStrategy.FAIL_FLOW),
                new FlowStep("two","Two",true,"",new StoredRequestTemplate("GET","https","api.test",443,"/two",List.of(),""),List.of(),List.of(),List.of(),FlowStep.StepErrorStrategy.FAIL_FLOW)),null,null,null);}
    private void copy() {var f=validFlow("source");source.addFlow(f);panel.copyFrom(f);}
    private <T>T field(String key,Class<T> type){try{Field f=ManualTestingPanel.class.getDeclaredField(key);f.setAccessible(true);return type.cast(f.get(panel));}catch(Exception e){throw new AssertionError(e);}}
    private void edit(String body){edited.set("PATCH /modified?path=/login.php HTTP/1.1\r\nHost: virtual.test\r\n\r\n"+body);modified.set(true);}

    @Test void rulesAreEditedInlineAsOnFlowiseSteps() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            var tabs=field("details",JTabbedPane.class);
            var rules=(dev.nquangit.corestra.ui.flowise.RuleSummaryPanel)named(tabs,null,dev.nquangit.corestra.ui.flowise.RuleSummaryPanel.class);
            assertTrue(rules.usesInlineEditor());
        });
    }
    private static java.awt.Component named(java.awt.Component root,String name,Class<?> type){
        if(type.isInstance(root))return root;
        if(root instanceof java.awt.Container c)for(var child:c.getComponents()){var f=named(child,name,type);if(f!=null)return f;}
        return null;}
    @Test void leftColumnHoldsStepsOverDetailTabsAndPopsThemOutAndBack() throws Exception {
        List<dev.nquangit.corestra.ui.component.PopOutWindow> windows=new ArrayList<>();
        dev.nquangit.corestra.ui.component.CollapsibleTabs[] split0=new dev.nquangit.corestra.ui.component.CollapsibleTabs[1];
        SwingUtilities.invokeAndWait(()->{copy();
            panel.popOutFactory=()->{var w=dev.nquangit.corestra.ui.component.PopOutTestWindows.headless();windows.add(w);return w;};
            var column=field("leftColumn",dev.nquangit.corestra.ui.flowise.StepDetailColumn.class);
            var tabs=field("details",JTabbedPane.class);var steps=field("steps",java.awt.Component.class);
            var split=column.split();
            assertEquals(List.of("Variables","Rules"),java.util.stream.IntStream.range(0,tabs.getTabCount()).mapToObj(tabs::getTitleAt).toList());
            assertTrue(SwingUtilities.isDescendingFrom(steps,split.getTopComponent()),"steps on top");
            assertTrue(SwingUtilities.isDescendingFrom(tabs,split.getBottomComponent()),"detail tabs below");
            var main=(javax.swing.JSplitPane)named(panel,"manualRequestListSplit");
            assertTrue(SwingUtilities.isDescendingFrom(column,main.getLeftComponent()));
            assertFalse(SwingUtilities.isDescendingFrom(tabs,main.getRightComponent()),"request | response keep the full height");
            tabs.setSelectedIndex(1);
            column.popOut();
            assertTrue(column.isPoppedOut());
            assertFalse(SwingUtilities.isDescendingFrom(tabs,column));
            assertTrue(SwingUtilities.isDescendingFrom(steps,column));
            assertEquals("Corestra · Manual · source (manual) › Step 1: One",dev.nquangit.corestra.ui.component.PopOutTestWindows.title(windows.getFirst()));
            // Panel hotkeys (Ctrl+S, Ctrl+Alt+D) resolve inside the detail window too.
            var popped=(javax.swing.JComponent)SwingUtilities.getAncestorNamed("manualPoppedDetail",tabs);
            assertNotNull(popped);
            var save=dev.nquangit.corestra.actions.Hotkeys.stroke(dev.nquangit.corestra.actions.HotkeyAction.MANUAL_SAVE);
            var name=popped.getInputMap(javax.swing.JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT).get(save);
            assertEquals("manualSave",name);
            assertNotNull(popped.getActionMap().get(name));
            assertNotNull(popped.getActionMap().get(popped.getInputMap(javax.swing.JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT)
                    .get(dev.nquangit.corestra.actions.Hotkeys.stroke(dev.nquangit.corestra.actions.HotkeyAction.TOGGLE_DETAILS))));
            column.popOut(); assertEquals(1,windows.size()); // again: focus only
            windows.getFirst().close();
            assertFalse(column.isPoppedOut());
            assertTrue(SwingUtilities.isDescendingFrom(tabs,split));
            assertEquals(1,tabs.getSelectedIndex());
            split0[0]=split;
        });
        SwingUtilities.invokeAndWait(()->{});
        assertEquals(dev.nquangit.corestra.ui.component.CollapsibleTabs.Mode.NORMAL,split0[0].mode());
    }
    @Test void detailViewIsKeptPerFlow() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();var first=manual.activeFlow();
            var tabs=field("details",JTabbedPane.class);tabs.setSelectedIndex(1);
            var second=validFlow("second");source.addFlow(second);panel.copyFrom(second);
            assertEquals(0,tabs.getSelectedIndex(),"new flow starts on Variables");
            manual.setActiveFlow(manual.flows().stream().filter(f->f.id().equals(first.id())).findFirst().orElseThrow());
            assertEquals(1,tabs.getSelectedIndex());
        });
    }
    private static java.awt.Component named(java.awt.Container root,String name){
        for(var c:root.getComponents()){if(name.equals(c.getName()))return c;if(c instanceof java.awt.Container k){var f=named(k,name);if(f!=null)return f;}}
        return null;
    }
    @Test void editingAndSwitchingRequestsSavesOnlyTheManualCopy() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();String first=manual.selectedStep().id();edit("{{value}}");manual.setSelectedStep(manual.activeFlow().steps().get(1));
            var savedStep=manualRepo.loadAll().getFirst().steps().getFirst();assertEquals("PATCH",savedStep.requestTemplate().method());assertEquals("{{value}}",savedStep.requestTemplate().body());
            assertEquals("original",source.flows().getFirst().steps().getFirst().requestTemplate().body());
            manual.setSelectedStep(manual.activeFlow().steps().getFirst());assertTrue(edited.get().contains("{{value}}"));assertEquals(first,manual.selectedStep().id());assertEquals(0,sends.get());});
    }
    private FlowStep step(int at){return manual.activeFlow().steps().get(at);}
    private JMenuItem version(int number,String label){
        for(var c:panel.versions.menu().getComponents())if(c instanceof JMenu m&&("version"+number).equals(m.getName()))
            for(var i:m.getMenuComponents())if(i instanceof JMenuItem item&&item.getText().startsWith(label))return item;
        throw new AssertionError("no \""+label+"\" for v"+number);}
    private JMenuItem saveVersion(){return java.util.Arrays.stream(panel.versions.menu().getComponents()).filter(c->"saveVersion".equals(c.getName())).map(JMenuItem.class::cast).findFirst().orElseThrow();}
    private void call(String name,Object... args){try{var m=java.util.Arrays.stream(ManualTestingPanel.class.getDeclaredMethods()).filter(x->x.getName().equals(name)).findFirst().orElseThrow();
        m.setAccessible(true);m.invoke(panel,args);}catch(ReflectiveOperationException e){throw new AssertionError(e);}}
    private boolean rowSays(String text){return any(field("steps",java.awt.Container.class),c->c instanceof JLabel l&&l.getText()!=null&&l.getText().contains(text));}
    private static boolean any(java.awt.Container root,java.util.function.Predicate<java.awt.Component> test){
        for(var c:root.getComponents())if(test.test(c)||c instanceof java.awt.Container k&&any(k,test))return true;return false;}

    @Test void sendAsSavesWhatIsTypedKeepsV1AndShowsInTheEditor() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();edit("typed");
            panel.setPeople(()->List.of(new dev.nquangit.corestra.session.SessionHeaderChoice("Alice","X-Corestra-User","Alice")));
            JPopupMenu menu;try{var m=dev.nquangit.corestra.ui.flowise.StepListPanel.class.getDeclaredMethod("rowMenu",FlowStep.class);m.setAccessible(true);menu=(JPopupMenu)m.invoke(field("steps",dev.nquangit.corestra.ui.flowise.StepListPanel.class),step(0));}catch(ReflectiveOperationException e){throw new AssertionError(e);}
            var send=java.util.Arrays.stream(menu.getComponents()).filter(c->c instanceof JMenu m&&"Send as".equals(m.getText())).map(JMenu.class::cast).findFirst().orElseThrow();
            send.getItem(1).doClick();
            assertEquals("typed",step(0).requestTemplate().body());assertTrue(step(0).requestTemplate().headerLines().contains("X-Corestra-User: Alice"));
            assertTrue(edited.get().contains("X-Corestra-User: Alice")&&edited.get().endsWith("typed"),edited.get());
            assertTrue(rowSays("as Alice"));assertEquals(0,sends.get());
            version(1,"Restore this request").doClick();
            assertEquals("original",step(0).requestTemplate().body());assertFalse(step(0).requestTemplate().headerLines().contains("X-Corestra-User: Alice"));
        });
    }
    @Test void theFirstEditKeepsV1AndARestoreCanBeUndone() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();
            assertFalse(panel.versions.button.isVisible(),"never edited: nothing to say");
            edit("broken");assertTrue(panel.commitDisplayed(true));
            assertEquals("v1 · edited ▾",panel.versions.button.getText());assertTrue(panel.versions.button.isVisible());assertTrue(rowSays("edited"));
            version(1,"Restore this request").doClick();
            assertEquals("original",step(0).requestTemplate().body());assertEquals("/one",step(0).requestTemplate().pathAndQuery());
            assertTrue(edited.get().endsWith("original"),"the editor shows it: "+edited.get());
            assertEquals("v1 ▾",panel.versions.button.getText());assertFalse(rowSays("edited"));
            assertFalse(version(1,"Restore this request").isEnabled(),"nothing to restore");
            panel.versions.undo(manual.activeFlow().id());
            assertEquals("broken",step(0).requestTemplate().body());assertTrue(edited.get().endsWith("broken"));
            assertEquals("v1 · edited ▾",panel.versions.button.getText());assertEquals(0,sends.get());
        });
    }
    @Test void typedTextCountsBeforeItIsSaved() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();edit("one");panel.commitDisplayed(true);modified.set(false);
            saveVersion().doClick();assertFalse(saveVersion().isEnabled(),saveVersion().getText());
            edit("typed");
            assertTrue(saveVersion().isEnabled());assertTrue(version(2,"Restore this request").isEnabled());
            version(2,"Restore this request").doClick();
            assertEquals("one",step(0).requestTemplate().body());
            panel.versions.undo(manual.activeFlow().id());assertEquals("typed",step(0).requestTemplate().body(),"typed text is saved before it is replaced");
        });
    }
    @Test void aRequestThatCannotBeSavedIsRestoredAfterAQuestion() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();edit("good");panel.commitDisplayed(true);modified.set(false);saveVersion().doClick();
            String bad="GET /a b c HTTP/1.1\r\nHost: x\r\n\r\n";edited.set(bad);modified.set(true);
            assertFalse(panel.commitDisplayed(false));
            List<String> asked=new ArrayList<>();
            panel.confirm=(message,verb)->{asked.add(message+"|"+verb);return false;};
            version(2,"Restore this request").doClick();
            assertEquals(bad,edited.get(),"Keep leaves the text");assertTrue(asked.getFirst().contains("request-line placeholders")&&asked.getFirst().endsWith("|Restore v2"),asked.toString());
            panel.confirm=(message,verb)->true;
            version(2,"Restore this request").doClick();
            assertTrue(edited.get().endsWith("good"),edited.get());assertFalse(modified.get());assertTrue(panel.commitDisplayed(true));
            assertEquals("v2 ▾",panel.versions.button.getText());
        });
    }
    @Test void restoringAllLeavesRulesOrderSwitchesAndNewRequestsAlone() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();edit("a");panel.commitDisplayed(true);modified.set(false);saveVersion().doClick();
            edit("b");panel.commitDisplayed(true);modified.set(false);
            manual.setSelectedStep(step(1));edit("c");panel.commitDisplayed(true);modified.set(false);
            var f=manual.activeFlow();var added=validFlow("x").steps().getFirst();
            manual.updateFlow(new FlowDefinition(f.id(),f.name(),"",true,List.of(f.steps().get(1).withEnabled(false),f.steps().get(0),
                    new FlowStep("added","Added",true,"",added.requestTemplate(),List.of(),List.of(),List.of(),FlowStep.StepErrorStrategy.FAIL_FLOW)),f.rules(),null,null));
            version(2,"Restore all requests · 2 differ").doClick();
            assertEquals(List.of("Two","One","Added"),manual.activeFlow().steps().stream().map(FlowStep::name).toList());
            assertFalse(step(0).enabled());assertEquals("/two",step(0).requestTemplate().pathAndQuery());assertEquals("a",step(1).requestTemplate().body());
            assertTrue(panel.versions.undoLabel().contains("Restored 2 requests to v2 · 1 added later stays"),panel.versions.undoLabel());
            manual.setSelectedStep(step(2));assertEquals("new ▾",panel.versions.button.getText());
            assertFalse(version(2,"Restore this request (not in v2)").isEnabled());
            manual.setSelectedStep(step(1));edit("later");panel.commitDisplayed(true);modified.set(false);
            List<String> asked=new ArrayList<>();
            panel.confirm=(message,verb)->{asked.add(message+"|"+verb);return false;};
            panel.versions.undo(manual.activeFlow().id());
            assertEquals("later",step(1).requestTemplate().body(),"Keep changes nothing");assertEquals("/two",step(0).requestTemplate().pathAndQuery());
            assertTrue(asked.getFirst().endsWith("• One|Replace"),asked.toString());
            assertNotNull(panel.versions.undoLabel(),"and the older text can still come back");
            panel.confirm=(message,verb)->true;
            panel.versions.undo(manual.activeFlow().id());
            assertEquals("b",step(1).requestTemplate().body());assertEquals("/modified?path=/login.php",step(0).requestTemplate().pathAndQuery());
        });
    }
    @Test void lookingAtSeveralVersionsNeverCostsTheTextThereWas() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();edit("a");panel.commitDisplayed(true);modified.set(false);saveVersion().doClick();
            edit("unsaved");panel.commitDisplayed(true);modified.set(false);
            version(1,"Restore this request").doClick();version(2,"Restore this request").doClick();version(2,"Delete v2").doClick();
            String flow=manual.activeFlow().id();
            for(int i=0;i<3;i++)panel.versions.undo(flow);
            assertEquals("unsaved",step(0).requestTemplate().body());assertEquals("v2 · edited ▾",panel.versions.button.getText());assertNull(panel.versions.undoLabel());
        });
    }
    @Test void aRequestAddedAfterV1IsLeftAloneByRestoreAll() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();edit("a");panel.commitDisplayed(true);modified.set(false);
            call("addRequest");edit("written");panel.commitDisplayed(true);modified.set(false);
            int added=manual.activeFlow().steps().size()-1;
            assertTrue(version(1,"Restore this request").isEnabled());
            version(1,"Restore all requests · 1 differs").doClick();
            assertEquals("original",step(0).requestTemplate().body());assertEquals("written",step(added).requestTemplate().body());
        });
    }
    @Test void aRequestSavedSinceTheRestoreCountsFromThatVersionAfterTheUndo() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();edit("a");panel.commitDisplayed(true);modified.set(false);saveVersion().doClick();
            version(1,"Restore all").doClick(); // the second request is equal in both versions
            edit("kept by v3");panel.commitDisplayed(true);modified.set(false);
            manual.setSelectedStep(step(1));edit("x");panel.commitDisplayed(true);modified.set(false);saveVersion().doClick();
            panel.confirm=(message,verb)->{throw new AssertionError("nothing would be lost: "+message);};
            panel.versions.undo(manual.activeFlow().id());
            assertEquals("v3 ▾",panel.versions.button.getText());assertEquals("a",step(0).requestTemplate().body());
        });
    }
    @Test void aFlowThatIsOnlyMissingKeepsItsVersions() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();edit("a");panel.commitDisplayed(true);modified.set(false);
            var all=manual.flows();
            manual.replaceAll(List.of());manual.replaceAll(all);manual.setActiveFlow(manual.flows().getFirst());
            assertEquals("v1 · edited ▾",panel.versions.button.getText(),"an undone import brings them back");
            panel.confirm=(message,verb)->true;call("deleteDraft",manual.activeFlow());panel.versionSaves().flush();
            assertFalse(saved.containsKey(ManualVersionStore.STORAGE_KEY),"a deleted flow takes them along");
        });
    }
    @Test void versionsAreNamedComparedDeletedAndSurviveAReload() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();edit("a");panel.commitDisplayed(true);modified.set(false);saveVersion().doClick();
            panel.versions.askName=now->"Clean";version(2,"Rename").doClick();
            version(1,"Compare").doClick();
            assertTrue(new String(comparerCalls.getFirst().get(0)).endsWith("original"));assertTrue(new String(comparerCalls.getFirst().get(1)).endsWith("a"));
            version(2,"Delete v2").doClick();
            assertEquals("v1 · edited ▾",panel.versions.button.getText());assertEquals("Save as v3",saveVersion().getText());
            panel.versions.undo(manual.activeFlow().id());assertEquals("v2 ▾",panel.versions.button.getText());
            assertThrows(AssertionError.class,()->version(1,"Delete"));
            panel.close();panel=newPanel.get();
            assertEquals("v2 ▾",panel.versions.button.getText());
            assertTrue(java.util.Arrays.stream(panel.versions.menu().getComponents()).anyMatch(c->c instanceof JMenu m&&m.getText().startsWith("✓ v2 · Clean · ")));
            panel.clearWorkspace();panel.versionSaves().flush();
            assertFalse(saved.containsKey(ManualVersionStore.STORAGE_KEY));
        });
    }
    private static List<String> menuLabels(JPopupMenu menu){return java.util.Arrays.stream(menu.getComponents()).map(c->c instanceof JMenuItem item?item.getText():"-").toList();}
    @Test void flowsAndRequestsCreateFromContextMenusInsteadOfButtons() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            assertEquals(List.of("New flow…","Copy from Flowise…","Copy Flowise group…"),menuLabels(panel.addMenu())); // the "+" tab
            assertNotNull(findNamed(panel,"manualEmptyNew")); // no flow yet: the empty state offers the same
            copy();
            var tabMenu=menuLabels(tabMenu(manual.activeFlow()));
            for(String label:List.of("Rename…","Duplicate","Analyze & apply rules…","Add to group","Change Color","Delete…"))assertTrue(tabMenu.contains(label),tabMenu.toString());
            assertFalse(tabMenu.contains("Disable"),tabMenu.toString()); // Flowise-only items stay in Flowise
            assertFalse(tabMenu.contains("Copy to Manual Testing"),tabMenu.toString());
            assertNull(findNamed(panel,"manualSave"));
            try{
                var steps=field("steps",dev.nquangit.corestra.ui.flowise.StepListPanel.class);
                Method row=steps.getClass().getDeclaredMethod("rowMenu",FlowStep.class);row.setAccessible(true);
                var labels=menuLabels((JPopupMenu)row.invoke(steps,manual.selectedStep()));
                assertEquals("Add request",labels.getFirst());assertTrue(labels.contains("Promote to Access Testing…"),labels.toString());
                Method empty=steps.getClass().getDeclaredMethod("emptyAreaMenu");empty.setAccessible(true);
                assertEquals(List.of("Add request"),menuLabels((JPopupMenu)empty.invoke(steps)));
                // Flowise lists stay unchanged unless they opt in.
                assertEquals(List.of(),menuLabels((JPopupMenu)empty.invoke(new dev.nquangit.corestra.ui.flowise.StepListPanel(source))));
            }catch(ReflectiveOperationException e){throw new AssertionError(e);}
        });
    }
    private JPopupMenu tabMenu(FlowDefinition flow){
        try{Method m=dev.nquangit.corestra.ui.flowise.FlowTabsPanel.class.getDeclaredMethod("buildTabContextMenu",FlowDefinition.class,FlowGroup.class);m.setAccessible(true);
            return (JPopupMenu)m.invoke(field("flowTabs",dev.nquangit.corestra.ui.flowise.FlowTabsPanel.class),flow,null);}catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    @SuppressWarnings("unchecked") private static List<dev.nquangit.corestra.ui.component.ChooserPopup.Option> flowOptions(dev.nquangit.corestra.ui.flowise.FlowTabsPanel tabs){
        try{Method m=dev.nquangit.corestra.ui.flowise.FlowTabsPanel.class.getDeclaredMethod("flowOptions");m.setAccessible(true);
            return (List<dev.nquangit.corestra.ui.component.ChooserPopup.Option>)m.invoke(tabs);}catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    private JComponent tabName(int index){return findNamed(field("flowTabs",dev.nquangit.corestra.ui.flowise.FlowTabsPanel.class).getTabComponentAt(index),"flowTabName");}
    @Test void flowTabsFollowActiveFlowAndSwitchOnTabSelection() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            copy(); var first=manual.activeFlow(); var second=new FlowDefinition("second","Second","",true,first.steps(),null,null,null);
            manual.addFlow(second); manual.setActiveFlow(second);
            var tabs=field("flowTabs",dev.nquangit.corestra.ui.flowise.FlowTabsPanel.class);
            assertEquals(3,tabs.getTabCount()); assertEquals(1,tabs.getSelectedIndex()); // two flows + "+"
            assertEquals(JTabbedPane.SCROLL_TAB_LAYOUT,tabs.getTabLayoutPolicy());
            tabs.setSelectedIndex(0);
            assertEquals(first.id(),manual.activeFlow().id());
            assertEquals("Not run · 2 requests",tabName(0).getToolTipText());
            assertEquals(List.of(true,false),flowOptions(tabs).stream().filter(o->!o.action()).map(dev.nquangit.corestra.ui.component.ChooserPopup.Option::current).toList());
        });
    }
    @Test void manualGroupsLabelQuickSwitchAndCopyingAFlowiseGroupDedupesSharedChildren() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            var child=validFlow("child");
            var trigger=new dev.nquangit.corestra.flow.control.StepAction("a","Child",true,dev.nquangit.corestra.flow.control.StepActionType.TRIGGER_FLOW,Map.of("flowId","child"));
            var rules=List.of(new dev.nquangit.corestra.flow.control.StepConditionActionRule("r","r",true,dev.nquangit.corestra.flow.control.ConditionMatchPolicy.ALL,List.of(),List.of(trigger)));
            var a=validFlow("a"); a=new FlowDefinition("a","a","",true,List.of(a.steps().getFirst().withConditionActionRules(rules)),null,null,null);
            var b=new FlowDefinition("b","b","",true,a.steps(),null,null,null);
            for(var f:List.of(child,a,b))source.addFlow(f);
            var group=new FlowGroup("g","Login",4,false,List.of("a","b"));
            var settings=new ProjectSettingsRepository(persistence);
            settings.save(settings.load().withFlowGroups(List.of(group)).withManualFlowGroups(List.of(new FlowGroup("taken","Login",0,false,List.of("gone")))));
            assertEquals(List.of(group),List.copyOf(panel.sourceGroups().keySet()));
            panel.copyGroupFrom(group,panel.sourceGroups().get(group));
            assertEquals(List.of("a (manual)","b (manual)","child (manual)"),manual.flows().stream().map(FlowDefinition::name).toList());
            var copied=settings.load().manualFlowGroups().getLast();
            assertEquals("Login (copy)",copied.name()); assertEquals(4,copied.color());
            assertEquals(List.of(group),settings.load().flowGroups()); // Flowise groups untouched
            assertEquals(manual.flows().stream().map(FlowDefinition::id).toList(),copied.flowIds());
                        var tabs=field("flowTabs",dev.nquangit.corestra.ui.flowise.FlowTabsPanel.class);
            assertEquals(5,tabs.getTabCount()); // group label, three flows, "+"
            assertEquals("Login (copy) a (manual)",flowOptions(tabs).getFirst().group()+" "+flowOptions(tabs).getFirst().label());
            assertEquals(0,sends.get());
        });
    }
    @Test void aCaseOfAScenarioBecomesANewFlowWithItsOwnActors() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            copy(); var before=manual.flows();
            var made=new dev.nquangit.corestra.manual.ManualFlowImporter().copy(validFlow("case"),List.of());
            panel.openCase(made,List.of(""),List.of());
            assertEquals(before,manual.flows().subList(0,before.size()));
            assertEquals(before.size()+1,manual.flows().size()); assertEquals(made.flows().getFirst().id(),manual.activeFlow().id());
            var actors=panel.lanes(manual.activeFlow().id());
            assertEquals(List.of("As captured"),actors.stream().map(l->l.name()).toList()); assertEquals(dev.nquangit.corestra.manual.ManualRunOptions.Mode.NONE,actors.getFirst().sessionMode());

            for(var name:List.of("alice","bob"))sessionManager.saveProfile(new SessionProfile("s-"+name,name,false,false,null,"a-"+name,null,null,null,List.of(),List.of()));
            panel.openCase(new dev.nquangit.corestra.manual.ManualFlowImporter().copy(validFlow("two"),List.of()),List.of("s-alice","s-bob"),List.of());
            assertEquals(List.of("alice FIXED s-alice true","bob FIXED s-bob true"),panel.lanes(manual.activeFlow().id()).stream().map(l->l.name()+" "+l.sessionMode()+" "+l.sessionProfileId()+" "+l.stripIdentity()).toList());
            var said=new java.util.ArrayList<String>();
            assertEquals(List.of("bob"),panel.actorsOf(List.of("gone","s-bob"),said).stream().map(l->l.name()).toList());
            assertTrue(said.getFirst().startsWith("The Session profile of one person was deleted"),said.toString());
            sessionManager.bind("s-alice","s-bob"); said.clear();
            assertEquals(1,panel.actorsOf(List.of("s-alice","s-bob"),said).size());
            assertTrue(said.getFirst().startsWith("Only the first person is an actor here"),said.toString());
            assertEquals(0,sends.get());
        });
    }
    @Test void aRefusedDeleteKeepsWhatIsTypedAndARefusedGroupCopyLeavesNoGroup() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            copy(); var second=validFlow("source2"); source.addFlow(second); panel.copyFrom(second);
            var variables=field("variables",javax.swing.table.DefaultTableModel.class);
            int rows=variables.getRowCount();
            variables.addRow(new Object[]{"typed","value"});
            refusedKey="corestra.manual.flows.document";
            assertThrows(IllegalStateException.class,()->manual.removeFlow(manual.activeFlow()));
            assertEquals(rows+1,variables.getRowCount());

            var settings=new ProjectSettingsRepository(persistence);
            assertThrows(IllegalStateException.class,()->panel.copyGroupFrom(new FlowGroup("g","Login",4,false,List.of("source")),List.of(source.flows().getFirst())));
            assertEquals(List.of(),settings.load().manualFlowGroups());
            assertEquals(2,manual.flows().size());

            refusedKey=null;
            manual.removeFlow(manual.activeFlow()); // the editor shows it: nothing of it is kept or written back
            assertEquals(1,manual.flows().size());
        });
    }
    @Test void duplicateCopiesSavedEditsAndProfileSelectionUnderUniqueNameAfterOriginal() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            copy(); var original=manual.activeFlow(); edit("dup-body");
            manual.addFlow(new FlowDefinition("other","Other","",true,List.of(),null,null,null));
            panel.duplicateDraft(original);
            var flows=manual.flows(); assertEquals(3,flows.size());
            var copy=flows.get(1); assertEquals(original.name()+" (copy)",copy.name()); assertNotEquals(original.id(),copy.id());
            assertEquals(copy.id(),manual.activeFlow().id());
            assertEquals("dup-body",copy.steps().getFirst().requestTemplate().body());
            assertEquals(0,sends.get());
            // Lane ids are per flow: Watch maps runs to lane ids, so a copy must not share them with the original.
            var originalIds=panel.lanes(original.id()).stream().map(ManualLane::id).toList();
            assertTrue(panel.lanes(copy.id()).stream().noneMatch(l->originalIds.contains(l.id())));
        });
    }
    @Test void invalidTargetPreventsSwitchAndKeepsUnsavedEditorContent() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();String first=manual.selectedStep().id();edit("keep-unsaved");field("target",JTextField.class).setText("https://api.test/not-an-origin");
            manual.setSelectedStep(manual.activeFlow().steps().get(1));assertEquals(first,manual.selectedStep().id());assertTrue(edited.get().contains("keep-unsaved"));
            assertEquals("original",manualRepo.loadAll().getFirst().steps().getFirst().requestTemplate().body());});
    }
    @Test void variableRowsCopyPlaceholderWithCtrlCAndValueWithCtrlShiftC() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();List<String> clip=new ArrayList<>();panel.clipboard=clip::add;
            field("variables",DefaultTableModel.class).addRow(new String[]{"token","s3cret"});
            JTable table=field("variableTable",JTable.class);table.setRowSelectionInterval(0,0);
            table.getActionMap().get("copy").actionPerformed(new java.awt.event.ActionEvent(table,0,"copy"));
            Object name=table.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke(java.awt.event.KeyEvent.VK_C,
                    java.awt.event.InputEvent.CTRL_DOWN_MASK|java.awt.event.InputEvent.SHIFT_DOWN_MASK));
            table.getActionMap().get(name).actionPerformed(new java.awt.event.ActionEvent(table,0,"copyValue"));
            assertEquals(List.of("{{token}}","s3cret"),clip);});
    }

    @Test void draftVariablesStaySeparateAreNotPersistedAndEditorsStayBounded() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();var first=manual.activeFlow();field("variables",DefaultTableModel.class).addRow(new String[]{"runtime","private-runtime-secret"});
            panel.copyFrom(source.flows().getFirst());var second=manual.activeFlow();assertEquals(0,field("variables",DefaultTableModel.class).getRowCount());
            for(int i=0;i<20;i++){manual.setActiveFlow(first);manual.setActiveFlow(second);}manual.setActiveFlow(first);
            assertEquals("private-runtime-secret",field("variables",DefaultTableModel.class).getValueAt(0,1));assertEquals(6,editorCount.get());
            assertTrue(saved.values().stream().noneMatch(v->v.contains("private-runtime-secret")));assertEquals(0,sends.get());});
    }
    @Test void changingSessionClearsVariablesByDefaultAndExplicitKeepOptionPreservesThem() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();var vars=field("variables",DefaultTableModel.class);vars.addRow(new String[]{"actorToken","x"});
            // Session moved from the toolbar combo into the actor chip editor.
            panel.updateLane(withMode(lane(0),ManualRunOptions.Mode.NONE));assertEquals(0,vars.getRowCount());
            vars.addRow(new String[]{"testObject","x-owned"});field("keepVariables",JCheckBox.class).setSelected(true);panel.updateLane(withMode(lane(0),ManualRunOptions.Mode.SCOPED));
            assertEquals("x-owned",vars.getValueAt(0,1));});
    }
    private ManualLane lane(int i){return panel.lanes(manual.activeFlow().id()).get(i);}
    private static ManualLane withMode(ManualLane l,ManualRunOptions.Mode mode){return new ManualLane(l.id(),l.name(),l.authProfileId(),l.dataProfileId(),mode,"");}
    private static ManualLane withProfiles(ManualLane l,String auth,String data){return new ManualLane(l.id(),l.name(),auth,data,l.sessionMode(),l.sessionProfileId());}
    private void selectLane(int i){panel.selectLane(lane(i).id());}
    /** Two lanes: the default (scoped) one and an added one, which starts without session injection. */
    private void twoLanes(){copy();panel.addLane();assertEquals(2,panel.lanes(manual.activeFlow().id()).size());assertEquals(ManualRunOptions.Mode.NONE,lane(1).sessionMode());selectLane(0);}

    @Test void oneLaneHidesMultiLaneControlsAndTwoLanesShowThem() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();
            for(var name:List.of("runMode","responseLaneRow","copyVariables"))assertFalse(field(name,JComponent.class).isVisible(),name);
            assertEquals(1,chips());assertFalse(findNamed(field("laneBar",JPanel.class),"laneRemove").isVisible());
            panel.addLane();assertEquals(2,chips());
            for(var name:List.of("runMode","responseLaneRow","copyVariables"))assertTrue(field(name,JComponent.class).isVisible(),name);
            assertEquals(List.of("All actors · one by one","All actors · in parallel","Selected actor only"),labels(field("runMode",JComboBox.class)));});
    }
    @Test void newActorsGetLowestUnusedShortNamesOrTheSuggestedAuthProfileName() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();
            assertEquals("A1",lane(0).name());
            panel.addLane();panel.addLane();assertEquals(List.of("A1","A2","A3"),panel.lanes(manual.activeFlow().id()).stream().map(ManualLane::name).toList());
            panel.removeLane(lane(1).id());panel.addLane();
            assertEquals(List.of("A1","A3","A2"),panel.lanes(manual.activeFlow().id()).stream().map(ManualLane::name).toList());
            accessRepo.saveAuthProfile(new dev.nquangit.corestra.auth.AuthProfile("a1","alice","","manual",Map.of("username","alice"),null,true));
            panel.addLane();assertEquals("alice",lane(3).name());});
    }
    @Test void firstPlusReplacesTheDefaultActorAndAnonymousProfilesComeLast() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();
            accessRepo.saveAuthProfile(new dev.nquangit.corestra.auth.AuthProfile("a1","alice","","manual",Map.of("username","alice"),null,true));
            accessRepo.saveAuthProfile(dev.nquangit.corestra.auth.AuthProfile.anonymous("anon","Anonymous - Shop","p1"));
            accessRepo.saveAuthProfile(new dev.nquangit.corestra.auth.AuthProfile("a2","bob","","manual",Map.of("username","bob"),null,true));
            assertEquals(List.of("alice","bob","Anonymous - Shop"),panel.addChoices().stream().map(dev.nquangit.corestra.auth.AuthProfile::name).toList());
            panel.addActor(panel.addChoices().getFirst(),true);
            assertEquals(List.of("alice"),panel.lanes(manual.activeFlow().id()).stream().map(ManualLane::name).toList(),"the untouched A1 is replaced");
            assertEquals(List.of("bob","Anonymous - Shop"),panel.addChoices().stream().map(dev.nquangit.corestra.auth.AuthProfile::name).toList());
            panel.addActor(panel.addChoices().getLast(),false);
            assertEquals(List.of("alice","Anonymous - Shop"),panel.lanes(manual.activeFlow().id()).stream().map(ManualLane::name).toList());});
    }
    @Test void theCompanyOfAnActorIsShownButNeverStored() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();
            for(var who:List.of(List.of("m1","maker","GLOBEX Ltd"),List.of("m2","maker","ACME Corp"),List.of("c2","checker","ACME Corp"),List.of("w","walk-in","")))
                accessRepo.saveAuthProfile(new dev.nquangit.corestra.auth.AuthProfile(who.get(0),who.get(1),"","manual",Map.of("username","x"),null,true).withGroup(who.get(2)));
            assertEquals(List.of("ACME Corp: maker","ACME Corp: checker","GLOBEX Ltd: maker","No group: walk-in","No group: Actor without Auth Profile"),
                    panel.addOptions(panel.addChoices(),true).stream().map(o->(o.group()==null?"No group":o.group())+": "+o.label()).toList());
            panel.addActor(accessRepo.authProfile("m1").orElseThrow(),true);panel.addActor(accessRepo.authProfile("m2").orElseThrow(),false);
            assertEquals(List.of("maker","maker"),panel.lanes(manual.activeFlow().id()).stream().map(ManualLane::name).toList(),"two companies: no (copy)");
            assertEquals(List.of("maker · GLOBEX Ltd","maker · ACME Corp"),responseLanes());
            accessRepo.saveAuthProfile(accessRepo.authProfile("m2").orElseThrow().withGroup("Initech"));
            selectLane(0);selectLane(1);
            assertEquals(List.of("maker · GLOBEX Ltd","maker · Initech"),responseLanes(),"a new company name shows at once");
            assertEquals("maker · Initech",panel.watchLaneLabel(lane(1).id()),"breakpoints and Watch say it too");
            panel.updateLane(lane(1).withName("A1"));panel.addActor(null,false);assertEquals("A2",lane(2).name());
            var tabs=new JTabbedPane();tabs.add(panel);tabs.add(new JPanel());var frame=new JPanel(new java.awt.BorderLayout()){@Override public boolean isShowing(){return true;}};frame.add(tabs);frame.addNotify();
            tabs.setSelectedIndex(1);
            accessRepo.saveAuthProfile(accessRepo.authProfile("m1").orElseThrow().withGroup("Umbrella"));
            field("variables",javax.swing.table.DefaultTableModel.class).addRow(new Object[]{"","half typed"});
            tabs.setSelectedIndex(0);
            assertEquals("maker · Umbrella",responseLanes().getFirst(),"coming back with an unfinished variable row");
            frame.removeNotify();});
    }
    private List<String> responseLanes(){JComboBox<?> combo=field("responseLane",JComboBox.class);return java.util.stream.IntStream.range(0,combo.getItemCount()).mapToObj(i->String.valueOf(combo.getItemAt(i))).toList();}
    @Test void aDisabledLinkedSessionIsEnabledOnRequestOrTheActorStripsTheCapturedIdentity() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();panel.addLane();
            accessRepo.saveAuthProfile(new dev.nquangit.corestra.auth.AuthProfile("a2","bob","","manual",Map.of("username","bob"),null,true));
            sessionManager.saveProfile(new SessionProfile("s-bob","bob",false,false,null,"a2",null,null,null,List.of(),List.of()));
            var bob=accessRepo.authProfiles().stream().filter(a->a.id().equals("a2")).findFirst().orElseThrow();
            List<String> asked=new ArrayList<>();
            panel.disabledSessionChoice=message->{asked.add(message);return 2;};
            panel.addActor(bob,false);
            assertEquals(2,panel.lanes(manual.activeFlow().id()).size(),"cancelled");
            panel.disabledSessionChoice=message->1;
            panel.addActor(bob,false);
            assertTrue(lane(2).stripIdentity(),"added without its session: the captured identity is stripped");
            panel.removeLane(lane(2).id());
            panel.disabledSessionChoice=message->0;
            panel.addActor(bob,false);
            assertTrue(sessionManager.profiles().stream().filter(p->p.id().equals("s-bob")).findFirst().orElseThrow().enabled());
            assertEquals(ManualRunOptions.Mode.FIXED,lane(2).sessionMode());assertEquals("s-bob",lane(2).sessionProfileId());assertFalse(lane(2).stripIdentity());
            assertTrue(asked.getFirst().contains("captured cookies"),asked.toString());});
    }
    @Test void chipsShowShortSessionLabelsAndXRemovesWithUndo() throws Exception {
        SwingUtilities.invokeAndWait(()->{twoLanes();
            assertEquals("default",panel.sessionLabel(lane(0)));assertEquals("no session",panel.sessionLabel(lane(1)));
            assertEquals("ask once",panel.sessionLabel(withMode(lane(1),ManualRunOptions.Mode.ASK)));
            var bar=field("laneBar",JPanel.class);var removed=lane(1);
            ((JButton)findAllNamed(bar,"laneRemove").get(1)).doClick();
            assertEquals(1,chips());assertEquals(List.of("A1"),panel.lanes(manual.activeFlow().id()).stream().map(ManualLane::name).toList());
            assertEquals("Undo: Removed actor A2",panel.laneUndo.label());
            panel.laneUndo.run();
            assertEquals(2,chips());assertEquals(removed,lane(1));assertFalse(panel.laneUndo.available());});
    }
    @Test void undoOfARemovedActorBringsBackItsPlaceVariablesAndResults() throws Exception {
        responder.set(r->ManualTestMessages.response("token"));
        SwingUtilities.invokeAndWait(()->{twoLanes();field("variables",DefaultTableModel.class).addRow(new String[]{"mine","alice"});invokeRun(0);});
        waitIdle();
        SwingUtilities.invokeAndWait(()->{
            String flow=manual.activeFlow().id();var first=lane(0);var before=panel.laneResults(flow).get(first.id());
            assertFalse(before.isEmpty());
            panel.removeLane(first.id());
            assertFalse(panel.laneResults(flow).containsKey(first.id()));
            panel.laneUndo.run();
            assertEquals(first,lane(0),"in its old place");
            assertEquals(before,panel.laneResults(flow).get(first.id()));
            assertEquals("alice",table().get("mine"));
            assertEquals(2,((Map<?,?>)field("runLanes",Map.class)).size(),"Flow Log and Watch still know its run");
        });
    }
    @Test void removedVariablesComeBackToTheirActorAndNeverOverwriteOneSetSince() throws Exception {
        SwingUtilities.invokeAndWait(()->{twoLanes();var vars=field("variables",DefaultTableModel.class);var t=field("variableTable",JTable.class);
            vars.addRow(new String[]{"a","1"});vars.addRow(new String[]{"b","2"});vars.addRow(new String[]{"c","3"});
            t.setRowSelectionInterval(0,1);
            t.getActionMap().get(t.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke("DELETE"))).actionPerformed(null);
            assertEquals(Map.of("c","3"),table());
            vars.addRow(new String[]{"b","new"});selectLane(1);
            panel.variableUndo.run();
            assertEquals(Map.of("a","1","b","new","c","3"),table(),"back on the actor it came from");
            assertEquals("a",vars.getValueAt(0,0));
            assertTrue(field("status",JTextField.class).getText().contains("left as they are now: b"));});
    }
    @Test void aLongVariableIsEditedWholeAndNeverInItsCell() throws Exception {
        String big="x".repeat(ManualVariablesView.SHOWN+10);
        List<String> shown=new ArrayList<>();
        SwingUtilities.invokeAndWait(()->{copy();var vars=field("variables",DefaultTableModel.class);var t=field("variableTable",JTable.class);
            vars.addRow(new String[]{"page",big});
            panel.fullValueEditor=(key,value)->{shown.add(key+value.length());return Optional.of(value+"!");};
            assertFalse(t.editCellAt(0,1));});
        SwingUtilities.invokeAndWait(()->{
            assertEquals(List.of("page"+big.length()),shown);
            assertEquals(big+"!",table().get("page"));
            var t=field("variableTable",JTable.class);
            t.editCellAt(0,1,new java.awt.event.KeyEvent(t,java.awt.event.KeyEvent.KEY_PRESSED,0,0,java.awt.event.KeyEvent.VK_A,'a'));});
        SwingUtilities.invokeAndWait(()->assertEquals(1,shown.size(),"typing over the row does not open it"));
    }
    private List<String> settings(){return findAllNamed(panel,"manualSetting").stream().map(c->((JButton)c).getText()).toList();}
    @Test void theBarNamesEverySettingThatChangesWhatIsSentOnlyWhileItIsNotTheDefault() throws Exception {
        SwingUtilities.invokeAndWait(()->{twoLanes();
            assertEquals(List.of(),settings());
            field("runMode",JComboBox.class).setSelectedIndex(2);
            panel.toggleBreakpoint(manual.activeFlow().steps().get(1).id());
            manual.updateFlow(withSteps(manual.activeFlow(),s->s.id().equals(manual.activeFlow().steps().get(1).id())
                    ?s.withManualInjectRulesEnabled(false).withSendModeOverride(dev.nquangit.corestra.persistence.HttpSendMode.PROXY_PIPELINE):s));
            field("tool",JComboBox.class).setSelectedItem("PROXY");field("origins",JTextField.class).setText("https://other.test");field("keepVariables",JCheckBox.class).setSelected(true);
            panel.optionsForm=form->true;panel.showOptions();
            assertEquals(List.of("Selected actor only","1 breakpoint","No inject rules: step 2","step 2 via Proxy","Rules as PROXY","1 extra origin","Keeps variables"),settings());
            field("runMode",JComboBox.class).setSelectedIndex(0);
            panel.toggleBreakpoint(manual.activeFlow().steps().get(1).id());
            assertFalse(settings().contains("1 breakpoint"));assertFalse(settings().contains("Selected actor only"));});
    }
    private static FlowDefinition withSteps(FlowDefinition f,java.util.function.UnaryOperator<FlowStep> change){
        return new FlowDefinition(f.id(),f.name(),f.description(),f.enabled(),f.steps().stream().map(change).toList(),f.rules(),f.aggregation(),f.triggerConfig());}
    @Test void settingsWithoutRoomAreCountedAndNamedAndTheStatusKeepsItsWidth() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            copy();for(int i=1;i<ManualLane.MAX_LANES;i++)panel.addLane();
            field("tool",JComboBox.class).setSelectedItem("PROXY");field("origins",JTextField.class).setText("https://other.test");field("keepVariables",JCheckBox.class).setSelected(true);
            panel.optionsForm=form->true;panel.showOptions();
            var bar=field("bar",JPanel.class);bar.setSize(1240,RunBar.HEIGHT);bar.doLayout();
            long shown=findAllNamed(bar,"manualSetting").stream().filter(java.awt.Component::isVisible).count();
            var more=(JButton)findNamed(bar,"manualMoreSettings");
            assertEquals(shown<3,more.isVisible());
            if(more.isVisible()){assertEquals("+"+(3-shown),more.getText());assertTrue(more.getToolTipText().contains("Keeps variables"));}
            assertTrue(field("status",JTextField.class).getParent().getWidth()>=RunBar.STATUS_MIN,"status "+field("status",JTextField.class).getParent().getWidth());});
    }
    @Test void theBarGrowsWithALargeFontAndTheStatusNeverGetsAFrame() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();
            var bar=field("bar",JPanel.class);var run=(JButton)findNamed(bar,"manualRunStop");
            assertEquals(RunBar.HEIGHT,bar.getPreferredSize().height);
            run.setPreferredSize(new java.awt.Dimension(120,44));for(java.awt.Container c=run.getParent();c!=null;c=c.getParent())c.invalidate();
            bar.setSize(1240,bar.getPreferredSize().height);bar.doLayout();
            int height=run.getParent().getParent().getHeight();assertTrue(height>=44,"cut to "+height);
            var status=field("status",JTextField.class);status.updateUI();
            assertEquals(new java.awt.Insets(0,0,0,0),status.getInsets());});
    }
    @Test void theStatusTooltipHoldsTheWholeText() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();panel.addLane();
            var status=field("status",JTextField.class);
            panel.removeLane(lane(1).id());
            assertEquals("Removed actor A2.",status.getText());assertEquals(status.getText(),status.getToolTipText());});
    }
    @Test void aRunResultLeavesTheBarWithItsFlow() throws Exception {
        responder.set(r->ManualTestMessages.response("ok"));
        SwingUtilities.invokeAndWait(()->{copy();invokeRun(2);});
        waitIdle();
        SwingUtilities.invokeAndWait(()->{
            assertEquals("Completed, 2 requests",field("status",JTextField.class).getText());
            var second=validFlow("second");manual.addFlow(second);manual.setActiveFlow(second);
            assertFalse(field("status",JTextField.class).getText().contains("Completed"));});
    }
    @Test void aRunThatLostItsSessionOrNamedSomebodyElseIsNotSimplyCompleted() throws Exception {
        responder.set(r->r.path().equals("/two")?ManualTestMessages.response("HTTP/1.1 302 Found\r\nLocation: /login\r\n\r\n"):ManualTestMessages.response("ok"));
        SwingUtilities.invokeAndWait(()->{copy();invokeRun(2);});
        waitIdle();
        SwingUtilities.invokeAndWait(()->{
            assertEquals("Finished · step 2 Two: not signed in (302, sent to /login), 2 requests",field("status",JTextField.class).getText());
            var chip=(JLabel)findLabelWith(panel,"1✓ 1!");
            assertTrue(chip.getToolTipText().contains("1 to check"),chip.getToolTipText());
            var pills=findAllNamed(panel,"requestHttpStatus").stream().map(c->((JLabel)c).getToolTipText()).toList();
            assertTrue(pills.getLast().contains("not signed in (302, sent to /login)"),pills.toString());});
    }
    private static java.awt.Component findLabelWith(java.awt.Component c,String text){
        if(c instanceof JLabel l&&text.equals(l.getText()))return l;
        if(c instanceof java.awt.Container k)for(var child:k.getComponents()){var found=findLabelWith(child,text);if(found!=null)return found;}return null;}
    @Test void deletingAFlowOrResettingAsksWithTheVerb() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();List<String> asked=new ArrayList<>();
            panel.confirm=(message,verb)->{asked.add(verb);return false;};
            var reset=java.util.Arrays.stream(panel.moreMenu().getComponents()).filter(c->c instanceof JMenuItem i&&i.getText().equals("Reset runtime…")).map(JMenuItem.class::cast).findFirst().orElseThrow();
            field("variables",DefaultTableModel.class).addRow(new String[]{"a","1"});
            reset.doClick();
            assertEquals(List.of("Reset runtime"),asked);assertEquals(Map.of("a","1"),table());});
    }
    private static List<JComponent> findAllNamed(java.awt.Component c,String name){List<JComponent> out=new ArrayList<>();
        if(c instanceof JComponent j&&name.equals(j.getName()))out.add(j);
        if(c instanceof java.awt.Container k)for(var child:k.getComponents())out.addAll(findAllNamed(child,name));return out;}
    private int chips(){return count(field("laneBar",JPanel.class),"laneChip");}
    private static int count(java.awt.Container c,String name){int n=0;for(var child:c.getComponents()){if(name.equals(child.getName()))n++;if(child instanceof java.awt.Container k)n+=count(k,name);}return n;}

    @Test void selectingALaneSwitchesVariablesAndResponseSwitch() throws Exception {
        SwingUtilities.invokeAndWait(()->{twoLanes();var vars=field("variables",DefaultTableModel.class);vars.addRow(new String[]{"mine","alice"});
            selectLane(1);assertEquals(Map.of(),table());assertEquals(1,field("responseLane",JComboBox.class).getSelectedIndex());
            vars.addRow(new String[]{"mine","bob"});
            selectLane(0);assertEquals(Map.of("mine","alice"),table());
            var combo=field("responseLane",JComboBox.class);combo.setSelectedIndex(1);assertEquals(Map.of("mine","bob"),table());});
    }
    @Test void resetLaneClearsOnlyThatLane() throws Exception {
        SwingUtilities.invokeAndWait(()->{twoLanes();var vars=field("variables",DefaultTableModel.class);vars.addRow(new String[]{"a","1"});
            selectLane(1);vars.addRow(new String[]{"b","2"});
            panel.resetLane(lane(0).id());assertEquals(Map.of("b","2"),table());
            selectLane(0);assertEquals(Map.of(),table());});
    }
    @Test void keepVariablesOnSharedOptionChangeKeepsEveryLane() throws Exception {
        SwingUtilities.invokeAndWait(()->{twoLanes();var vars=field("variables",DefaultTableModel.class);vars.addRow(new String[]{"a","1"});
            selectLane(1);vars.addRow(new String[]{"b","2"});selectLane(0);
            panel.optionsForm=form->{((JCheckBox)findNamed(form,"manualOptionKeep")).setSelected(true);
                ((dev.nquangit.corestra.ui.component.ChipField)findNamed(form,"manualOptionOrigins")).setValues(List.of("https://other.test"));return true;};
            panel.showOptions();
            assertTrue(field("keepVariables",JCheckBox.class).isSelected());assertEquals("https://other.test",field("origins",JTextField.class).getText());
            assertEquals(Map.of("a","1"),table());selectLane(1);assertEquals(Map.of("b","2"),table());});
    }
    @Test void breakpointTabOptionIsAUserPreferenceSavedOnOk() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();
            assertEquals(ManualSwapDialog.OpenTab.VARIABLES,panel.breakpointTab());
            panel.optionsForm=form->{((JComboBox<?>)findNamed(form,"manualOptionBreakpointTab")).setSelectedItem(ManualSwapDialog.OpenTab.BODY);return false;};
            panel.showOptions();assertEquals(ManualSwapDialog.OpenTab.VARIABLES,panel.breakpointTab(),"Cancel keeps the preference");
            panel.optionsForm=form->{((JComboBox<?>)findNamed(form,"manualOptionBreakpointTab")).setSelectedItem(ManualSwapDialog.OpenTab.LAST_USED);return true;};
            panel.showOptions();assertEquals("LAST_USED",prefs.get(ManualTestingPanel.BREAKPOINT_TAB_PREF));
            panel.optionsForm=form->{assertEquals(ManualSwapDialog.OpenTab.LAST_USED,((JComboBox<?>)findNamed(form,"manualOptionBreakpointTab")).getSelectedItem());return false;};
            panel.showOptions();});
    }
    @Test void optionsApplyOnlyOnOkAndResetBindingsOnlyWhenToolOrOriginsChange() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();var vars=field("variables",DefaultTableModel.class);vars.addRow(new String[]{"a","1"});
            AtomicInteger shown=new AtomicInteger();
            // Cancel: edits in the form are discarded, nothing is reset.
            panel.optionsForm=form->{shown.incrementAndGet();((JComboBox<?>)findNamed(form,"manualOptionTool")).setSelectedItem("PROXY");return false;};
            panel.showOptions();assertEquals("REPEATER",field("tool",JComboBox.class).getSelectedItem());assertEquals(Map.of("a","1"),table());
            // OK without tool/origin changes keeps the runtime.
            panel.optionsForm=form->{shown.incrementAndGet();((JCheckBox)findNamed(form,"manualOptionKeep")).setSelected(true);return true;};
            panel.showOptions();assertTrue(field("keepVariables",JCheckBox.class).isSelected());assertEquals(Map.of("a","1"),table());
            // OK with a new tool and origins: applied together, runtime reset once (Keep variables off → cleared).
            panel.optionsForm=form->{shown.incrementAndGet();((JCheckBox)findNamed(form,"manualOptionKeep")).setSelected(false);
                ((JComboBox<?>)findNamed(form,"manualOptionTool")).setSelectedItem("PROXY");
                ((dev.nquangit.corestra.ui.component.ChipField)findNamed(form,"manualOptionOrigins")).setValues(List.of(" https://sso.test "));return true;};
            panel.showOptions();
            assertEquals("PROXY",field("tool",JComboBox.class).getSelectedItem());assertEquals("https://sso.test",field("origins",JTextField.class).getText());
            assertEquals(Map.of(),table());assertEquals(3,shown.get());assertEquals(0,sends.get());});
    }
    @Test void focusLeavingTheEditorSavesQuietlyAndInvalidTemplatesStayUnsaved() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();var editor=field("request",HttpRequestEditor.class).uiComponent();var elsewhere=field("variableTable",JTable.class);
            edit("saved-on-blur");
            panel.focusMoved(editor,field("target",JTextField.class)); // still inside the editor pair: nothing saved yet
            assertEquals("original",manualRepo.loadAll().getFirst().steps().getFirst().requestTemplate().body());
            panel.focusMoved(editor,elsewhere);
            assertEquals("saved-on-blur",manualRepo.loadAll().getFirst().steps().getFirst().requestTemplate().body());
            assertTrue(modified.get(),"a save must not rewrite the editor (caret/undo)");
            edit("not-saved");field("target",JTextField.class).setText("https://api.test/not-an-origin");
            panel.focusMoved(field("target",JTextField.class),elsewhere); // no dialog: headless would throw
            assertEquals("saved-on-blur",manualRepo.loadAll().getFirst().steps().getFirst().requestTemplate().body());
            assertTrue(field("status",JTextField.class).getText().startsWith("Template not saved"));assertEquals(0,sends.get());});
    }
    @Test void aRequestThatCannotBeStoredStaysInTheEditorAndIsSavedLater() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();String stored=manual.selectedStep().requestTemplate().body();var editor=field("target",JTextField.class);
            edit("typed-text");storeFull=true;panel.focusMoved(editor,null);
            assertEquals(stored,manual.selectedStep().requestTemplate().body(),"memory is what is stored");
            assertTrue(edited.get().contains("typed-text"),"the typed request stays in the editor");
            assertTrue(field("status",JTextField.class).getText().contains("project file is full"));
            storeFull=false;panel.focusMoved(editor,null);
            assertEquals("typed-text",manualRepo.loadAll().getFirst().steps().getFirst().requestTemplate().body());assertEquals(0,sends.get());});
    }
    @Test void flowTabsReorderByDropPersistTheOrderAndLockDuringRuns() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();var first=manual.activeFlow();
            manual.addFlow(new FlowDefinition("second","Second","",true,List.of(),null,null,null));
            manual.addFlow(new FlowDefinition("third","Third","",true,List.of(),null,null,null));
            manual.setActiveFlow(first);
            var tabs=field("flowTabs",dev.nquangit.corestra.ui.flowise.FlowTabsPanel.class);
            tabs.drop(new FlowGroups.Tab(first,null),3,false); // drag the first tab onto "+" = the end
            assertEquals(List.of("second","third",first.id()),manualRepo.loadAll().stream().map(FlowDefinition::id).toList());
            assertEquals(first.id(),manual.activeFlow().id()); assertEquals(2,tabs.getSelectedIndex());
            // A run locks switching and reordering: the tab snaps back and the status line says why.
            setRunning(true);
            tabs.setSelectedIndex(0);
            assertEquals(first.id(),manual.activeFlow().id());
            assertTrue(field("status",JTextField.class).getText().startsWith("Stop the run"));
            tabs.drop(new FlowGroups.Tab(first,null),0,false);
            assertEquals(List.of("second","third",first.id()),manual.flows().stream().map(FlowDefinition::id).toList());
            setRunning(false);
            tabs.drop(new FlowGroups.Tab(first,null),0,false);
            assertEquals(List.of(first.id(),"second","third"),manual.flows().stream().map(FlowDefinition::id).toList());
            assertEquals(0,sends.get());});
    }
    private void setRunning(boolean value){try{Method m=ManualTestingPanel.class.getDeclaredMethod("setRunning",boolean.class);m.setAccessible(true);m.invoke(panel,value);}catch(ReflectiveOperationException e){throw new AssertionError(e);}}
    @Test void changingSessionAndProfileWithKeepVariablesDropsTheOldProfileValues() throws Exception {
        accessRepo.saveAuthProfile(new dev.nquangit.corestra.auth.AuthProfile("a1","Alice","","manual",Map.of("username","alice","tenant","t-alice"),null,true));
        accessRepo.saveAuthProfile(new dev.nquangit.corestra.auth.AuthProfile("a2","Bob","","manual",Map.of("username","bob"),null,true));
        SwingUtilities.invokeAndWait(()->{copy();panel.updateLane(withProfiles(lane(0),"a1",""));
            field("variables",DefaultTableModel.class).addRow(new String[]{"mine","x"});
            field("keepVariables",JCheckBox.class).setSelected(true);
            panel.updateLane(withProfiles(withMode(lane(0),ManualRunOptions.Mode.NONE),"a2",""));
            assertEquals(Map.of("mine","x","credentials.username","bob"),table());});
    }
    @Test void profileValuesFollowAChangeUnlessTheUserEditedThem() throws Exception {
        accessRepo.saveAuthProfile(new dev.nquangit.corestra.auth.AuthProfile("a1","Alice","","manual",Map.of("username","alice","tenant","t1"),null,true));
        SwingUtilities.invokeAndWait(()->{copy();panel.updateLane(withProfiles(lane(0),"a1",""));
            var vars=field("variables",DefaultTableModel.class);
            for(int i=0;i<vars.getRowCount();i++)if("credentials.tenant".equals(vars.getValueAt(i,0)))vars.setValueAt("mine",i,1);});
        accessRepo.saveAuthProfile(new dev.nquangit.corestra.auth.AuthProfile("a1","Alice","","manual",Map.of("username","alice2","tenant","t2"),null,true));
        panel.authStateChanged();
        SwingUtilities.invokeAndWait(()->{});
        SwingUtilities.invokeAndWait(()->assertEquals(Map.of("credentials.username","alice2","credentials.tenant","mine"),table()));
    }
    @Test void copyVariablesCopiesDataButNotIdentity() throws Exception {
        SwingUtilities.invokeAndWait(()->{twoLanes();var vars=field("variables",DefaultTableModel.class);
            vars.addRow(new String[]{"objectId","7"});vars.addRow(new String[]{"credentials.username","alice"});
            panel.copyVariablesTo(lane(1).id());selectLane(1);assertEquals(Map.of("objectId","7"),table());});
    }
    @Test void testAsTheOtherActorsCopiesTheReferenceVariablesAndRunsTheStepForEveryActor() throws Exception {
        SwingUtilities.invokeAndWait(()->{twoLanes();var vars=field("variables",DefaultTableModel.class);
            vars.addRow(new String[]{"objectId","7"});vars.addRow(new String[]{"credentials.username","alice"});
            field("runMode",JComboBox.class).setSelectedIndex(2);
            panel.testAsOtherActors(manual.activeFlow().steps().getFirst().id(),lane(0).id());});
        waitIdle();
        SwingUtilities.invokeAndWait(()->{
            assertEquals(2,sends.get(),"the step ran once per actor");
            assertEquals(0,field("runMode",JComboBox.class).getSelectedIndex(),"every actor");
            assertTrue(field("status",JTextField.class).getText().contains("objectId of"),field("status",JTextField.class).getText());
            selectLane(1);assertNull(table().get("objectId"),"lent for that send only");assertNull(table().get("credentials.username"),"identity is not copied");});
    }
    @Test void anUnfinishedVariableRowDoesNotKeepOldResultsAfterAnImport() throws Exception {
        SwingUtilities.invokeAndWait(()->{twoLanes();invokeRun(0);});
        waitIdle();
        SwingUtilities.invokeAndWait(()->{
            assertFalse(panel.laneResults(manual.activeFlow().id()).isEmpty());
            var vars=field("variables",DefaultTableModel.class);
            vars.addRow(new String[]{"a","1"});vars.addRow(new String[]{"a","2"});
            panel.resetRuntimeExcept(java.util.Set.of());
            assertTrue(panel.laneResults(manual.activeFlow().id()).values().stream().allMatch(Map::isEmpty));
            assertNull(table().get("a"));
            assertTrue(field("status",JTextField.class).getText().contains("dropped"),field("status",JTextField.class).getText());});
    }
    @Test void invalidLaneSetIsRejectedAndNotStored() throws Exception {
        SwingUtilities.invokeAndWait(()->{twoLanes();String before=saved.get(ManualLaneStore.STORAGE_KEY);
            // Both lanes on the scoped session would share one identity.
            assertThrows(IllegalArgumentException.class,()->panel.updateLane(withMode(lane(1),ManualRunOptions.Mode.SCOPED)));
            assertEquals(before,saved.get(ManualLaneStore.STORAGE_KEY));assertEquals(ManualRunOptions.Mode.NONE,lane(1).sessionMode());});
    }
    @Test void twoLaneRunRunsBothLanesWithPerLaneDotsResultsAndWatchKeys() throws Exception {
        AtomicInteger singleRowHeight=new AtomicInteger();
        SwingUtilities.invokeAndWait(()->{copy();
            // One actor: compact single-line rows, no dots line.
            assertNull(findNamed(laneRow(0),"laneDotsLine"));singleRowHeight.set(laneRow(0).getPreferredSize().height);
            panel.addLane();selectLane(0);invokeRun(0);});
        waitIdle();
        SwingUtilities.invokeAndWait(()->{
            assertEquals(2,sends.get());
            assertEquals(List.of(ManualRunProgress.State.COMPLETED,ManualRunProgress.State.COMPLETED),laneStates(0));
            var results=panel.laneResults(manual.activeFlow().id());
            assertEquals(2,results.size());
            for(var lane:List.of(lane(0),lane(1))){var r=results.get(lane.id()).get(manual.selectedStep().id());assertNotNull(r,lane.name());assertTrue(r.response().contains("token"));}
            // Watch keys: a lane run resolves to its lane id; unknown runs keep their run id.
            @SuppressWarnings("unchecked") var runs=(Map<String,ManualTestingPanel.LaneKey>)field("runLanes",Map.class);
            assertEquals(2,runs.size());
            runs.forEach((runId,key)->assertEquals(key.laneId(),panel.watchLaneKey(runId)));
            assertEquals("other-run",panel.watchLaneKey("other-run"));
            // Labels in the global Watch results ("Manual · <lane>"): lane name, else a stable "Run N".
            assertEquals(lane(1).name(),panel.watchLaneLabel(lane(1).id()));
            assertEquals("Run 1",panel.watchLaneLabel("other-run"));assertEquals("Run 2",panel.watchLaneLabel("another"));assertEquals("Run 1",panel.watchLaneLabel("other-run"));
            assertTrue(((JLabel)findAllNamed(field("laneBar",JPanel.class),"laneSummary").get(1)).getToolTipText().startsWith(lane(1).name()+" · last run: "));
            assertTrue(tabName(0).getToolTipText().startsWith("Last run per actor: Done · Done · "),tabName(0).getToolTipText());
            // Lane dots are labelled with actor names.
            assertTrue(findNamed(laneRow(0),"laneStatusDots").getToolTipText().startsWith("A1: "));
            // ...on their own line under the method/state line, which makes the row taller.
            assertEquals("laneDotsLine",findNamed(laneRow(0),"laneStatusDots").getParent().getName());
            assertTrue(laneRow(0).getPreferredSize().height>singleRowHeight.get(),laneRow(0).getPreferredSize().height+" vs "+singleRowHeight.get());
            // "Selected actor only": only the selected lane runs.
            field("runMode",JComboBox.class).setSelectedIndex(2);invokeRun(0);});
        waitIdle();
        SwingUtilities.invokeAndWait(()->assertEquals(3,sends.get()));
    }
    @Test void stepRowFollowsTheSelectedActorAndChipsSummariseEachActor() throws Exception {
        responder.set(request -> ManualTestMessages.response("HTTP/1.1 " + (sends.get() == 1 ? "201 Created" : "403 Forbidden") + "\r\n\r\nactor-" + sends.get()));
        SwingUtilities.invokeAndWait(()->{twoLanes();invokeRun(0);});
        waitIdle();
        SwingUtilities.invokeAndWait(()->{
            assertEquals("201",((JLabel)findNamed(laneRow(0),"requestHttpStatus")).getText());
            selectLane(1);
            // Switching actor redraws the row with that actor's result, not the most severe one.
            assertEquals("403",((JLabel)findNamed(laneRow(0),"requestHttpStatus")).getText());
            var tip=findNamed(laneRow(0),"laneStatusDots").getToolTipText();
            assertTrue(tip.contains("HTTP 201")&&tip.contains("HTTP 403"),tip);
            var bar=field("laneBar",JPanel.class);
            var summaries=findAllNamed(bar,"laneSummary");
            assertEquals(2,summaries.size());
            for(var label:summaries){assertTrue(label.isVisible());assertEquals("1✓",((JLabel)label).getText());}
        });
    }
    @Test void compareMatrixGroupsLanesPersistsMarksAcrossRuntimeResetAndSendsStepToComparer() throws Exception {
        responder.set(request -> ManualTestMessages.response("HTTP/1.1 " + (sends.get() == 1 ? "201 Created" : "403 Forbidden") + "\r\n\r\nactor-" + sends.get()));
        SwingUtilities.invokeAndWait(()->{twoLanes();invokeRun(0);});
        waitIdle();
        SwingUtilities.invokeAndWait(()->{
            var compare=field("compareView",ManualCompareView.class);
            assertTrue(java.util.stream.IntStream.range(0,field("details",JTabbedPane.class).getTabCount())
                    .noneMatch(i->"Compare".equals(field("details",JTabbedPane.class).getTitleAt(i))),"Compare is a rail view, not a detail tab");
            var root=new JTabbedPane();root.addTab("Manual Testing",panel);
            var rail=new dev.nquangit.corestra.ui.component.ViewRail(new dev.nquangit.corestra.ui.component.OverlayHost(root),root);
            panel.setViewRail(rail);
            assertSame(field("ifThenView",dev.nquangit.corestra.ui.flowise.ConditionActionPanel.class),rail.show(ManualTestingPanel.IF_THEN_VIEW),"If/Then is a rail view too");
            assertSame(compare,rail.show("Compare"));
            var row=compare.result().rows().getFirst();
            var cells=List.copyOf(row.cells().values());
            assertEquals(201,cells.get(0).status());assertEquals(403,cells.get(1).status());
            assertEquals(List.of("A","B"),cells.stream().map(dev.nquangit.corestra.manual.ManualLaneMatrix.Cell::group).toList());
            int builds=compare.matrixBuilds;
            panel.refreshCompare();
            assertEquals(builds,compare.matrixBuilds,"unchanged exchanges are not recomputed on refresh");
            compare.sendStep(row.stepId());
            assertEquals(1,comparerCalls.size());assertEquals(2,comparerCalls.getFirst().size());
            var mark=new ManualMark(ManualMark.Kind.NOTE,"reviewed by tester");
            compare.marks().put(row.stepId(),mark); field("markStore",ManualMarkStore.class).save();
            invokeResetRuntime();
            assertEquals(mark,compare.marks().get(row.stepId()),"marks are the tester's and persist across runtime reset");
            assertTrue(saved.get(ManualMarkStore.STORAGE_KEY).contains("reviewed by tester"));
        });
    }

    @Test void promotionRequestUsesCommittedSnapshotLanesSwapsAndMarksWithoutSending() throws Exception {
        accessRepo.saveAuthProfile(new dev.nquangit.corestra.auth.AuthProfile("a1","Alice","","manual",Map.of("username","alice"),null,true));
        accessRepo.saveDataProfile(dev.nquangit.corestra.access.data.DataProfile.enabled("d1","Alice data","a1",Map.of("orderId","7")));
        SwingUtilities.invokeAndWait(()->{
            copy();panel.updateLane(withProfiles(lane(0),"a1","d1"));panel.addLane();
            manual.setSelectedStep(manual.activeFlow().steps().get(1));edit("promoted-body");
            String flowId=manual.activeFlow().id(),stepId=manual.selectedStep().id(),fromLane=lane(0).id(),toLane=lane(1).id();
            @SuppressWarnings("unchecked") var events=(Map<String,List<ManualSwapModel.SwapEvent>>)field("swapEventsByFlow",Map.class);
            events.put(flowId,List.of(new ManualSwapModel.SwapEvent(stepId,"orderId",fromLane,toLane,"9")));
            var mark=new ManualMark(ManualMark.Kind.VULNERABLE,"cross-actor access");
            field("compareView",ManualCompareView.class).marks().put(stepId,mark);

            ManualPromotionPlanner.Request request=panel.promotionRequest();

            assertEquals(stepId,request.targetStepId());
            assertEquals("promoted-body",request.flow().steps().get(1).requestTemplate().body());
            assertEquals(2,request.lanes().size());
            assertEquals("a1",request.lanes().getFirst().authProfileId());
            assertEquals("d1",request.lanes().getFirst().dataProfileId());
            assertEquals(Set.of("credentials.username","data.orderId"),request.lanes().getFirst().knownVariables());
            assertTrue(request.lanes().stream().allMatch(lane->lane.expected()==dev.nquangit.corestra.access.matrix.ExpectedResult.REVIEW));
            assertEquals(List.of(new ManualPromotionPlanner.Swap(stepId,"orderId",fromLane,toLane,"9")),request.swaps());
            assertEquals(mark,request.marks().get(stepId));
            assertEquals(0,sends.get());
        });
    }
    private JPanel laneRow(int row) {
        try {
            var steps = field("steps", dev.nquangit.corestra.ui.flowise.StepListPanel.class);
            var f = steps.getClass().getDeclaredField("listContainer"); f.setAccessible(true);
            return (JPanel) ((JPanel) f.get(steps)).getComponent(row);
        } catch (Exception e) { throw new AssertionError(e); }
    }
    @SuppressWarnings("unchecked")
    private List<ManualRunProgress.State> laneStates(int row) {
        try {
            var steps = field("steps", dev.nquangit.corestra.ui.flowise.StepListPanel.class);
            var f = steps.getClass().getDeclaredField("listContainer"); f.setAccessible(true);
            return (List<ManualRunProgress.State>) ((JPanel) ((JPanel) f.get(steps)).getComponent(row)).getClientProperty("laneExecutionStates");
        } catch (Exception e) { throw new AssertionError(e); }
    }
    @Test void runSelectedCommitsTemplateSendsOnlyOneAndKeepsFocusOnItsResponse() throws Exception {
        AtomicReference<String> selected=new AtomicReference<>();
        SwingUtilities.invokeAndWait(()->{copy();selected.set(manual.selectedStep().id());edit("manual-body");
            try {Method run=ManualTestingPanel.class.getDeclaredMethod("run",int.class);run.setAccessible(true);run.invoke(panel,0);}catch(Exception e){throw new AssertionError(e);}});
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5);
        while(System.nanoTime()<deadline){AtomicBoolean done=new AtomicBoolean();SwingUtilities.invokeAndWait(()->{try{panel.assertIdle();done.set(true);}catch(IllegalStateException ignored){}});if(done.get())break;Thread.sleep(10);}
        SwingUtilities.invokeAndWait(()->{panel.assertIdle();assertEquals(1,sends.get());assertEquals(selected.get(),manual.selectedStep().id());
            assertEquals("manual-body",manual.activeFlow().steps().getFirst().requestTemplate().body());
            assertTrue(field("response",HttpResponseEditor.class).getResponse().bodyToString().contains("token"));});
    }
    @Test void cleanupClearsOnlyManualConfigurationAndRuntime() throws Exception {
        SwingUtilities.invokeAndWait(()->{copy();panel.clearWorkspace();assertTrue(manualRepo.loadAll().isEmpty());assertEquals(1,source.flows().size());assertNull(manual.activeFlow());});
    }
    @Test void requestInjectionGatePreservesRuleFlagsAndSurvivesSelectionDuplicationAndPersistence() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            var gate = field("applyInjectRules", JCheckBox.class);
            assertFalse(gate.isEnabled());
            copy(); installRetainedRules();
            var rules = manual.selectedStep().injectRules();
            String firstId = manual.selectedStep().id();
            assertTrue(gate.isEnabled()); assertTrue(gate.isSelected());
            edit("saved-before-toggle"); gate.doClick();
            assertFalse(manual.selectedStep().manualInjectRulesEnabled());
            assertEquals(rules, manual.selectedStep().injectRules());
            assertEquals("saved-before-toggle", manual.selectedStep().requestTemplate().body());
            assertFalse(manualRepo.loadAll().getFirst().steps().getFirst().manualInjectRulesEnabled());
            manual.setSelectedStep(manual.activeFlow().steps().get(1)); assertTrue(gate.isSelected());
            manual.setSelectedStep(manual.activeFlow().steps().getFirst()); assertFalse(gate.isSelected());
            try {
                // Duplicate now lives only in the shared step list's right-click menu.
                var steps = field("steps", dev.nquangit.corestra.ui.flowise.StepListPanel.class);
                Method duplicate = steps.getClass().getDeclaredMethod("duplicateStep", FlowStep.class); duplicate.setAccessible(true); duplicate.invoke(steps, manual.selectedStep());
            } catch (Exception e) { throw new AssertionError(e); }
            assertFalse(gate.isSelected()); assertFalse(manual.selectedStep().manualInjectRulesEnabled());
            assertEquals(rules, manual.selectedStep().injectRules());
            var savedFlow = manual.activeFlow();
            panel.copyFrom(source.flows().getFirst()); assertTrue(gate.isSelected());
            manual.setActiveFlow(savedFlow); manual.setSelectedStep(savedFlow.steps().stream().filter(s -> s.id().equals(firstId)).findFirst().orElseThrow());
            assertFalse(gate.isSelected()); gate.doClick(); assertTrue(gate.isSelected());
            assertEquals(List.of(true, false), manual.selectedStep().injectRules().stream().map(dev.nquangit.corestra.flow.rule.InjectRule::enabled).toList());
            assertEquals(rules, manual.selectedStep().injectRules());
            assertEquals("original", source.flows().getFirst().steps().getFirst().requestTemplate().body());
            assertEquals(0, sends.get());
        });
    }

    @Test void reversibleGateChangesActualRequestsAndCannotBeToggledDuringExecution() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        var last = new AtomicReference<HttpRequest>();
        responder.set(request -> {
            last.set(request); entered.countDown();
            try { assertTrue(release.await(5, TimeUnit.SECONDS)); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new RuntimeException(e); }
            return ManualTestMessages.response("ok");
        });
        try {
            SwingUtilities.invokeAndWait(() -> {
                copy();
                installRetainedRules(); field("applyInjectRules", JCheckBox.class).doClick(); invokeRun(0);
            });
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                var gate = field("applyInjectRules", JCheckBox.class);
                assertFalse(gate.isEnabled()); gate.doClick(); assertFalse(gate.isSelected());
                assertFalse(manual.selectedStep().manualInjectRulesEnabled());
            });
            release.countDown(); waitIdle();
            assertFalse(last.get().hasHeader("X-Active")); assertFalse(last.get().hasHeader("X-Disabled"));
            SwingUtilities.invokeAndWait(() -> {
                assertTrue(field("applyInjectRules", JCheckBox.class).isEnabled());
                field("applyInjectRules", JCheckBox.class).doClick(); invokeRun(0);
            });
            waitIdle(); assertEquals("active-value", last.get().headerValue("X-Active")); assertFalse(last.get().hasHeader("X-Disabled"));
            assertEquals(2, sends.get());
        } finally { release.countDown(); }
    }

    @Test void profileSelectorsReplaceProfileValuesKeepUserRowsAndAreRememberedPerFlow() throws Exception {
        accessRepo.saveAuthProfile(new dev.nquangit.corestra.auth.AuthProfile("a1","Alice","","manual",Map.of("username","alice"),null,true));
        accessRepo.saveAuthProfile(new dev.nquangit.corestra.auth.AuthProfile("a2","Bob","","manual",Map.of("username","bob"),null,true));
        accessRepo.saveDataProfile(dev.nquangit.corestra.access.data.DataProfile.enabled("d1","Alice data","a1",Map.of("id","7")));
        SwingUtilities.invokeAndWait(()->{
            copy(); var first=manual.activeFlow(); var vars=field("variables",DefaultTableModel.class); vars.addRow(new String[]{"mine","x"});
            // Auth/Data selection moved from the Variables tab into the actor chip editor (per lane).
            assertEquals(List.of("None","Alice","Bob"),labels(panel.authChoices(""))); assertEquals(List.of("None","Alice data — data of Alice"),labels(panel.dataChoices("","")));
            assertEquals(List.of("None","Alice data"),labels(panel.dataChoices("a1","")));
            panel.updateLane(withProfiles(lane(0),"a1","d1"));
            assertEquals(Map.of("mine","x","credentials.username","alice","data.id","7"),table());
            // #110: another actor's Data Profile is kept and loaded (cross-actor / IDOR test).
            panel.updateLane(withProfiles(lane(0),"a2","d1"));
            assertEquals("d1",lane(0).dataProfileId());
            assertEquals(List.of("Manual actor "+lane(0).name()+" of \""+first.name()+"\""),panel.actorsWithData("d1"));
            assertEquals(Map.of("mine","x","credentials.username","bob","data.id","7"),table());
            assertTrue(((JComponent)field("laneBar",JPanel.class).getComponent(1)).getToolTipText().contains("Alice data (data of Alice)"));
            panel.updateLane(withProfiles(lane(0),"a2",""));
            assertEquals(Map.of("mine","x","credentials.username","bob"),table());
            panel.copyFrom(source.flows().getFirst()); assertEquals("",lane(0).authProfileId()); assertEquals(Map.of(),table());
            manual.setActiveFlow(first); assertEquals("a2",lane(0).authProfileId()); assertEquals("bob",table().get("credentials.username"));
            // Restart: a new panel over the same project data restores the selection and reloads its values.
            panel.close(); panel=newPanel.get(); manual.setActiveFlow(null); manual.setActiveFlow(first);
            assertEquals("a2",lane(0).authProfileId());
            assertEquals(Map.of("credentials.username","bob"),table());
            accessRepo.deleteAuthProfile("a2"); manual.setActiveFlow(null); manual.setActiveFlow(first);
            assertEquals("(missing) deleted Auth Profile",labels(panel.authChoices(lane(0).authProfileId())).getLast());
            assertTrue(saved.values().stream().noneMatch(v->v.contains("bob")));
            assertEquals(0,sends.get());
        });
    }
    @Test void eightActorsWithLongNamesStayOnOneLineInsideA1280WideWindowAndOptionsStaysVisible() throws Exception {
        SwingUtilities.invokeAndWait(()->{
            copy(); for(int i=1;i<ManualLane.MAX_LANES;i++)panel.addLane();
            for(int i=0;i<ManualLane.MAX_LANES;i++){var l=lane(i);panel.updateLane(new ManualLane(l.id(),"very.long.actor.name."+i+"@corp.example.test",l.authProfileId(),l.dataProfileId(),l.sessionMode(),l.sessionProfileId()));}
            var north=(JPanel)((java.awt.BorderLayout)findNamed(panel,"manualBody").getLayout()).getLayoutComponent(java.awt.BorderLayout.NORTH);
            north.setSize(1240,200);north.doLayout();for(var row:north.getComponents())row.doLayout();
            var bar=field("laneBar",JPanel.class);bar.setSize(bar.getWidth(),bar.getPreferredSize().height);bar.doLayout();
            assertEquals(ManualLane.MAX_LANES,chips());
            int rowHeight=findNamed(bar,"laneChip").getPreferredSize().height;
            assertTrue(bar.getPreferredSize().height<rowHeight*3/2,"chips stay on one line");
            assertTrue(findNamed(bar,"laneOverflow").isVisible(),"chips that do not fit go to the +N menu");
            for(var chip:findAllNamed(bar,"laneChip")){
                if(!chip.isVisible())continue;
                assertTrue(chip.getX()+chip.getWidth()<=bar.getWidth(),"chip cut off");
                assertTrue(chip.getToolTipText().startsWith("very.long.actor.name."),"full name in tooltip");
            }
            var options=findNamed(panel,"manualMore");var east=options.getParent();
            assertTrue(east.getX()+east.getWidth()<=1240&&options.isVisible());
            assertTrue(bar.getX()>0&&bar.getX()+bar.getWidth()<=east.getX());
        });
    }
    private static List<String> labels(JComboBox<?> combo){List<String> out=new ArrayList<>();for(int i=0;i<combo.getItemCount();i++)out.add(combo.getItemAt(i).toString());return out;}
    private static List<String> labels(List<?> items){return items.stream().map(Object::toString).toList();}
    private Map<String,String> table(){var vars=field("variables",DefaultTableModel.class);Map<String,String> out=new HashMap<>();for(int i=0;i<vars.getRowCount();i++)out.put((String)vars.getValueAt(i,0),(String)vars.getValueAt(i,1));return out;}

    private void installRetainedRules() {
        var active = new dev.nquangit.corestra.flow.rule.InjectRule("active", "Active", true,
                dev.nquangit.corestra.flow.rule.InjectRule.Target.REQUEST_HEADER, "X-Active",
                dev.nquangit.corestra.flow.rule.InjectRule.ValueSourceType.STATIC, "", "active-value", null);
        var disabled = new dev.nquangit.corestra.flow.rule.InjectRule("disabled", "Disabled", false,
                dev.nquangit.corestra.flow.rule.InjectRule.Target.REQUEST_HEADER, "X-Disabled",
                dev.nquangit.corestra.flow.rule.InjectRule.ValueSourceType.STATIC, "", "disabled-value", null);
        var flow = manual.activeFlow(); var step = manual.selectedStep().withInjectRules(List.of(active, disabled));
        manual.updateFlow(new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(),
                flow.steps().stream().map(s -> s.id().equals(step.id()) ? step : s).toList(), flow.rules(), flow.aggregation(), flow.triggerConfig()));
    }
    @Test void fullHeightLogSwitchKeepsUnsavedRequestAndReusesNativeEditors() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            copy(); edit("unsaved-test-value");
            FlowEditorLogPanel view = findView(panel); assertNotNull(view);
            for (int i = 0; i < 20; i++) { view.showLog(true); assertTrue(view.isLogVisible()); view.showLog(false); }
            assertTrue(modified.get()); assertTrue(edited.get().contains("unsaved-test-value"));
            assertEquals(6, editorCount.get()); assertEquals(0, sends.get());
            manual.setSelectedStep(manual.activeFlow().steps().get(1));
            assertEquals("unsaved-test-value", manualRepo.loadAll().getFirst().steps().getFirst().requestTemplate().body());
        });
    }
    private static FlowEditorLogPanel findView(java.awt.Component component) {
        if (component instanceof FlowEditorLogPanel view) return view;
        if (component instanceof java.awt.Container container) for (var child : container.getComponents()) {
            var found = findView(child); if (found != null) return found;
        }
        return null;
    }
    @Test void runAllUpdatesRowsDuringBlockedRequestsWithoutChangingSelectionEditorOrPersistence() throws Exception {
        var first = new CountDownLatch(1); var second = new CountDownLatch(1); var releaseFirst = new CountDownLatch(1); var releaseSecond = new CountDownLatch(1);
        responder.set(r -> {
            try {
                if (sends.get() == 1) { first.countDown(); assertTrue(releaseFirst.await(5, TimeUnit.SECONDS)); }
                if (sends.get() == 2) { second.countDown(); assertTrue(releaseSecond.await(5, TimeUnit.SECONDS)); }
                return ManualTestMessages.response("HTTP/1.1 " + (sends.get() == 1 ? "302 Found" : "403 Forbidden") + "\r\n\r\nresult");
            } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new RuntimeException(e); }
        });
        Map<String, String> persisted = new HashMap<>(); AtomicReference<String> selection = new AtomicReference<>();
        try {
            SwingUtilities.invokeAndWait(() -> {
                copy(); selection.set(manual.selectedStep().id()); persisted.putAll(saved); invokeRun(2);
            });
            assertTrue(first.await(5, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(ManualRunProgress.State.RUNNING, rowState(0)); assertEquals(ManualRunProgress.State.NOT_RUN, rowState(1));
                assertEquals("", rowCode(0)); assertEquals("", rowCode(1));
                assertEquals(persisted, saved); edit("prepared-for-next-run");
            });
            releaseFirst.countDown(); assertTrue(second.await(5, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(ManualRunProgress.State.COMPLETED, rowState(0)); assertEquals(ManualRunProgress.State.RUNNING, rowState(1));
                assertEquals("302", rowCode(0)); assertEquals("", rowCode(1));
                assertEquals(selection.get(), manual.selectedStep().id()); assertTrue(edited.get().contains("prepared-for-next-run"));
                assertEquals(persisted, saved); assertEquals(6, editorCount.get());
            });
            releaseSecond.countDown(); waitIdle();
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(ManualRunProgress.State.COMPLETED, rowState(0)); assertEquals(ManualRunProgress.State.COMPLETED, rowState(1));
                assertEquals("302", rowCode(0)); assertEquals("403", rowCode(1));
                assertEquals(selection.get(), manual.selectedStep().id()); assertTrue(edited.get().contains("prepared-for-next-run"));
                assertTrue(findNamed(field("laneBar", JPanel.class), "laneSummary").getToolTipText().contains("2/2 done"));
            });
        } finally { releaseFirst.countDown(); releaseSecond.countDown(); }
    }
    @Test void runStopButtonFollowsTheRunAndNeverSticks() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        responder.set(r -> { entered.countDown(); try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new RuntimeException("cancelled"); } return ManualTestMessages.response("ok"); });
        try {
            SwingUtilities.invokeAndWait(() -> { copy(); assertEquals("Run", field("runStop", JButton.class).getText()); invokeRun(2); });
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> {
                JButton b = field("runStop", JButton.class);
                assertEquals("Stop", b.getText()); assertTrue(b.isEnabled());
                assertFalse(field("rangeButton", JButton.class).isEnabled(), "range locked while running");
                b.doClick();
                assertEquals("Stopping…", b.getText()); assertFalse(b.isEnabled(), "no second stop while stopping");
            });
            waitIdle();
            SwingUtilities.invokeAndWait(() -> {
                JButton b = field("runStop", JButton.class);
                assertEquals("Run", b.getText()); assertTrue(b.isEnabled());
                assertTrue(field("rangeButton", JButton.class).isEnabled());
            });
        } finally { release.countDown(); }
    }

    @Test void rangeChoiceIsReadBackAndUnknownValuesFallBackToRunAll() {
        assertEquals(ManualTestingPanel.Range.TO, ManualTestingPanel.Range.parse("TO"));
        assertEquals(ManualTestingPanel.Range.ALL, ManualTestingPanel.Range.parse(null));
        assertEquals(ManualTestingPanel.Range.ALL, ManualTestingPanel.Range.parse("bogus"));
    }

    @Test void stoppingRunAndStartingAnotherClearsOldColorsAndDoesNotSendRemainingRequests() throws Exception {
        var entered = new CountDownLatch(1); var release = new CountDownLatch(1);
        responder.set(r -> { entered.countDown(); try { release.await(5, TimeUnit.SECONDS); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new RuntimeException("cancelled"); } return ManualTestMessages.response("ok"); });
        try {
            SwingUtilities.invokeAndWait(() -> { copy(); invokeRun(2); }); assertTrue(entered.await(5, TimeUnit.SECONDS));
            SwingUtilities.invokeAndWait(() -> field("runStop", JButton.class).doClick()); waitIdle();
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(1, sends.get()); assertEquals(ManualRunProgress.State.STOPPED, rowState(0)); assertEquals(ManualRunProgress.State.NOT_RUN, rowState(1));
            });
            responder.set(r -> ManualTestMessages.response("ok"));
            SwingUtilities.invokeAndWait(() -> invokeRun(0)); waitIdle();
            SwingUtilities.invokeAndWait(() -> {
                assertEquals(ManualRunProgress.State.COMPLETED, rowState(0)); assertEquals(ManualRunProgress.State.SKIPPED, rowState(1));
                assertEquals(2, sends.get());
            });
        } finally { release.countDown(); }
    }
    @Test void breakpointContinueAppliesVariablesStoresSwapsAndResetClearsSwapEvents() throws Exception {
        List<HttpRequest> requests = Collections.synchronizedList(new ArrayList<>());
        responder.set(request -> { requests.add(request); return ManualTestMessages.response("ok"); });
        AtomicInteger pauses = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            copy();
            var flow = manual.activeFlow();
            var second = flow.steps().get(1).withRequestTemplate(new StoredRequestTemplate(
                    "POST", "https", "api.test", 443, "/two", List.of(), "{{token}}"));
            manual.updateFlow(new FlowDefinition(flow.id(), flow.name(), flow.description(), flow.enabled(),
                    List.of(flow.steps().getFirst(), second), flow.rules(), flow.aggregation(), flow.triggerConfig()));
            breakpointButton(1).doClick();
            panel.pauseHandlers = (pausedFlow, onSwaps) -> pause -> {
                pauses.incrementAndGet();
                String laneId = pause.lanes().getFirst().lane().laneId();
                onSwaps.accept(List.of(new ManualSwapModel.SwapEvent(pause.nextStep().id(), "token", laneId, laneId, "changed")));
                return new ManualLaneRunner.Decision(ManualLaneRunner.Action.CONTINUE,
                        Map.of(laneId, Map.of("token", "changed")), Map.of());
            };
            invokeRun(2);
        });
        waitIdle();
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(1, pauses.get());
            assertEquals(List.of("original", "changed"), requests.stream().map(HttpRequest::bodyToString).toList());
            assertEquals(1, panel.swapEvents(manual.activeFlow().id()).size());
            invokeResetRuntime();
            assertTrue(panel.swapEvents(manual.activeFlow().id()).isEmpty());
        });
    }

    @Test void breakpointSkipMarksEveryLaneSkippedAndSendsNoSkippedRequest() throws Exception {
        AtomicInteger pauses = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            twoLanes(); breakpointButton(1).doClick();
            panel.pauseHandlers = (flow, onSwaps) -> pause -> {
                pauses.incrementAndGet();
                return ManualLaneRunner.Decision.of(ManualLaneRunner.Action.SKIP_STEP);
            };
            invokeRun(2);
        });
        waitIdle();
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(1, pauses.get()); assertEquals(2, sends.get());
            assertEquals(List.of(ManualRunProgress.State.SKIPPED, ManualRunProgress.State.SKIPPED), laneStates(1));
        });
    }

    @Test void anActorStoppedAtABreakpointIsShownAsStoppedNotCompleted() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            twoLanes(); breakpointButton(1).doClick();
            panel.pauseHandlers = (flow, onSwaps) -> pause -> new ManualLaneRunner.Decision(ManualLaneRunner.Action.CONTINUE, Map.of(), Map.of(), Map.of(),
                    Set.of(pause.lanes().getLast().lane().laneId()));
            invokeRun(2);
        });
        waitIdle();
        SwingUtilities.invokeAndWait(() -> {
            assertEquals(3, sends.get());
            assertEquals(List.of(ManualRunProgress.State.COMPLETED, ManualRunProgress.State.STOPPED), laneStates(1));
            assertTrue(field("status", JTextField.class).getText().contains("Stopped at breakpoint before"), field("status", JTextField.class).getText());
        });
    }

    @Test void stopInterruptsAnOpenBreakpointAndSendsNothingMore() throws Exception {
        CountDownLatch paused = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            copy(); breakpointButton(1).doClick();
            panel.pauseHandlers = (flow, onSwaps) -> pause -> {
                paused.countDown();
                new CountDownLatch(1).await();
                return ManualLaneRunner.Decision.of(ManualLaneRunner.Action.CONTINUE);
            };
            invokeRun(2);
        });
        assertTrue(paused.await(5, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> field("runStop", JButton.class).doClick());
        waitIdle();
        assertEquals(1, sends.get());
    }

    @Test void renderToHereSendsEarlierRequestsShowsTheRenderedOneAndViewsCycle() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            copy(); manual.setSelectedStep(manual.activeFlow().steps().get(1));
            invokeRun(4);
        });
        waitIdle();
        assertEquals(1, sends.get(), "only the earlier request was sent");
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(field("renderedLeft", HttpRequestEditor.class).getRequest().toString().startsWith("GET /two"));
            assertEquals("Rendered", field("leftView", JComboBox.class).getSelectedItem(), "render switches the left side to Rendered");
            assertEquals("Response", field("rightView", JComboBox.class).getSelectedItem());
            assertTrue(field("renderedInfoLeft", JLabel.class).getText().startsWith("Rendered, not sent"));
            assertEquals("Rendered", prefs.get(ManualTestingPanel.LEFT_VIEW_PREF));
            field("rightView", JComboBox.class).setSelectedItem("Rendered");
            assertEquals("Template", field("leftView", JComboBox.class).getSelectedItem(), "Rendered moves sides instead of showing twice");
            invokeRun(4);
        });
        waitIdle();
        assertEquals(2, sends.get());
        SwingUtilities.invokeAndWait(() -> {
            assertEquals("Template", field("leftView", JComboBox.class).getSelectedItem(), "a side already on Rendered is kept");
            assertEquals("Rendered", field("rightView", JComboBox.class).getSelectedItem());
            panel.cycleView();
            assertEquals("Rendered", field("leftView", JComboBox.class).getSelectedItem());
            assertEquals("Response", field("rightView", JComboBox.class).getSelectedItem());
            invokeRun(3);
        });
        waitIdle();
        assertEquals(4, sends.get(), "run to here sends the first request and the selected one");
    }

    @Test void requestsStaySelectableWhileARunIsInProgress() throws Exception {
        CountDownLatch paused = new CountDownLatch(1), resume = new CountDownLatch(1);
        SwingUtilities.invokeAndWait(() -> {
            copy(); breakpointButton(1).doClick();
            panel.pauseHandlers = (flow, onSwaps) -> pause -> {
                paused.countDown();
                resume.await(5, TimeUnit.SECONDS);
                return ManualLaneRunner.Decision.of(ManualLaneRunner.Action.STOP);
            };
            manual.setSelectedStep(manual.activeFlow().steps().get(1));
            invokeRun(2);
        });
        assertTrue(paused.await(5, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(breakpointButton(1).isEnabled(), "the step list is locked during a run");
            String first = manual.activeFlow().steps().get(0).id();
            manual.setSelectedStep(manual.activeFlow().steps().get(0));
            assertEquals(first, field("displayedStep", String.class), "the clicked request is shown mid-run");
        });
        resume.countDown();
        waitIdle();
        SwingUtilities.invokeAndWait(() -> assertTrue(breakpointButton(1).isEnabled()));
    }

    @Test void flowWithoutBreakpointUsesTheUnpausedRunPath() throws Exception {
        AtomicInteger pauses = new AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            copy();
            panel.pauseHandlers = (flow, onSwaps) -> pause -> {
                pauses.incrementAndGet();
                return ManualLaneRunner.Decision.of(ManualLaneRunner.Action.STOP);
            };
            invokeRun(2);
        });
        waitIdle();
        assertEquals(0, pauses.get()); assertEquals(2, sends.get());
    }

    private JButton breakpointButton(int row) {
        try {
            var steps = field("steps", dev.nquangit.corestra.ui.flowise.StepListPanel.class);
            var f = steps.getClass().getDeclaredField("listContainer"); f.setAccessible(true);
            return (JButton) findNamed(((JPanel) f.get(steps)).getComponent(row), "stepBreakpointGutter");
        } catch (Exception e) { throw new AssertionError(e); }
    }
    private static JComponent findNamed(java.awt.Component component, String name) {
        if (component instanceof JComponent c && name.equals(c.getName())) return c;
        if (component instanceof java.awt.Container container) for (var child : container.getComponents()) {
            var found = findNamed(child, name); if (found != null) return found;
        }
        return null;
    }
    private void invokeResetRuntime() {
        try { Method reset = ManualTestingPanel.class.getDeclaredMethod("resetRuntime"); reset.setAccessible(true); reset.invoke(panel); }
        catch (Exception e) { throw new AssertionError(e); }
    }
    private ManualRunProgress.State rowState(int row) {
        try {
            var steps = field("steps", dev.nquangit.corestra.ui.flowise.StepListPanel.class);
            var f = steps.getClass().getDeclaredField("listContainer"); f.setAccessible(true);
            return (ManualRunProgress.State) ((JPanel) ((JPanel) f.get(steps)).getComponent(row)).getClientProperty("executionState");
        } catch (Exception e) { throw new AssertionError(e); }
    }
    private String rowCode(int row) {
        try {
            var steps = field("steps", dev.nquangit.corestra.ui.flowise.StepListPanel.class);
            var f = steps.getClass().getDeclaredField("listContainer"); f.setAccessible(true);
            return findHttpCode(((JPanel) f.get(steps)).getComponent(row));
        } catch (Exception e) { throw new AssertionError(e); }
    }
    private static String findHttpCode(java.awt.Component component) {
        if (component instanceof JLabel label && "requestHttpStatus".equals(label.getName())) return label.getText();
        if (component instanceof java.awt.Container c) for (var child : c.getComponents()) { String value = findHttpCode(child); if (value != null) return value; }
        return null;
    }
    @Test void manualSidebarKeepsUserWidthWithOversizedNativeEditorsAcrossFlowsAndViews() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            copy(); var first = manual.activeFlow();
            var split = (JSplitPane) ((java.awt.BorderLayout) findNamed(panel, "manualBody").getLayout()).getLayoutComponent(java.awt.BorderLayout.CENTER);
            split.setSize(1100, 700); split.doLayout(); split.setDividerLocation(360); split.doLayout();
            field("request", HttpRequestEditor.class).uiComponent().setMinimumSize(new java.awt.Dimension(1800, 800));
            field("response", HttpResponseEditor.class).uiComponent().setMinimumSize(new java.awt.Dimension(1800, 800));
            panel.copyFrom(source.flows().getFirst()); split.doLayout(); assertEquals(360, split.getLeftComponent().getWidth());
            manual.setActiveFlow(first); split.setSize(1400, 700); split.doLayout(); assertEquals(360, split.getLeftComponent().getWidth());
            var view = (FlowEditorLogPanel) ((java.awt.Container) split.getRightComponent()).getComponent(0); view.showLog(true); split.doLayout(); assertEquals(360, split.getLeftComponent().getWidth());
            view.showLog(false); split.doLayout(); assertEquals(360, split.getLeftComponent().getWidth());
            assertEquals(6, editorCount.get());
        });
    }
    private void invokeRun(int mode) { try { Method run=ManualTestingPanel.class.getDeclaredMethod("run",int.class);run.setAccessible(true);run.invoke(panel,mode); } catch(Exception e) { throw new AssertionError(e); } }
    private void waitIdle() throws Exception {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (System.nanoTime() < deadline) {
            AtomicBoolean done = new AtomicBoolean(); SwingUtilities.invokeAndWait(() -> { try { panel.assertIdle(); done.set(true); } catch (IllegalStateException ignored) { } });
            if (done.get()) return; Thread.sleep(10);
        }
        fail("Manual run did not finish");
    }

    @Test void aDeletedStepComesBackAsTyped() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            copy();
            var step = manual.activeFlow().steps().getFirst();
            manual.setSelectedStep(step);
            edit("typed-by-user");
            var steps = field("steps", dev.nquangit.corestra.ui.flowise.StepListPanel.class);
            try {
                Method remove = steps.getClass().getDeclaredMethod("removeStep", FlowStep.class); remove.setAccessible(true);
                remove.invoke(steps, step);
                Field undo = steps.getClass().getDeclaredField("undo"); undo.setAccessible(true);
                ((dev.nquangit.corestra.ui.component.UndoSlot) undo.get(steps)).run();
            } catch (ReflectiveOperationException e) { throw new AssertionError(e); }
            assertEquals("typed-by-user", manual.activeFlow().steps().getFirst().requestTemplate().body());
        });
    }
    @Test void removeAllVariablesLeavesTheOnesTheFilterHides() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            copy();
            var model = field("variables", DefaultTableModel.class); model.setRowCount(0);
            for (String key : List.of("token", "id", "token2")) model.addRow(new String[]{key, "v"});
            var table = field("variableTable", JTable.class);
            assertFalse(table.editCellAt(-1, 1, null)); // F2 with nothing selected
            field("variablesView", ManualVariablesView.class).filterField().setText("token");
            assertEquals(2, table.getRowCount());
            panel.removeShownVariables();
            assertEquals(1, model.getRowCount());
            assertEquals("id", model.getValueAt(0, 0));
        });
    }

    @Test void anAnswerTheLastRunDidNotBringIsShownAsEarlierRun() throws Exception {
        SwingUtilities.invokeAndWait(() -> { copy(); invokeRun(2); }); waitIdle();
        String flow = manual.activeFlow().id(), first = manual.activeFlow().steps().get(0).id(), second = manual.activeFlow().steps().get(1).id();
        String laneId = lane(0).id();
        SwingUtilities.invokeAndWait(() -> {
            assertFalse(panel.laneResults(flow).get(laneId).get(second).earlier());
            manual.setSelectedStep(manual.activeFlow().steps().get(1));
            assertFalse(field("renderedInfoRight", JLabel.class).isVisible());
            breakpointButton(1).doClick();
            panel.pauseHandlers = (f, onSwaps) -> pause -> ManualLaneRunner.Decision.of(ManualLaneRunner.Action.STOP);
            invokeRun(2);
        });
        waitIdle();
        SwingUtilities.invokeAndWait(() -> {
            var results = panel.laneResults(flow).get(laneId);
            assertFalse(results.get(first).earlier());
            assertTrue(results.get(second).earlier(), "the run stopped before this step");
            String status = field("status", JTextField.class).getText();
            assertTrue(status.contains("Stopped at breakpoint before") && status.contains("after 1 request"), status);
            assertEquals(ManualRunProgress.State.STOPPED, rowState(1));
            manual.setSelectedStep(manual.activeFlow().steps().get(1));
            var info = field("renderedInfoRight", JLabel.class);
            assertTrue(info.isVisible() && info.getText().matches("\\d\\d:\\d\\d:\\d\\d"), info.getText());
            manual.setSelectedStep(manual.activeFlow().steps().get(0));
            assertFalse(info.isVisible());
            breakpointButton(1).doClick(); invokeRun(0); // step 1 only: what is known about step 2 stays
        });
        waitIdle();
        SwingUtilities.invokeAndWait(() -> {
            assertTrue(panel.laneResults(flow).get(laneId).get(second).earlier());
            manual.setSelectedStep(manual.activeFlow().steps().get(1)); invokeRun(0);
        });
        waitIdle();
        SwingUtilities.invokeAndWait(() -> assertFalse(panel.laneResults(flow).get(laneId).get(second).earlier()));
    }

    @Test void anActionThatFailsAfterAGoodAnswerIsAFailureNotASuccess() throws Exception {
        SwingUtilities.invokeAndWait(() -> {
            copy(); var flow = manual.activeFlow(); var steps = new ArrayList<>(flow.steps());
            var retry = new dev.nquangit.corestra.flow.control.StepConditionActionRule("r", "again", true, null, List.of(),
                    List.of(new dev.nquangit.corestra.flow.control.StepAction("a", "Gone", true, dev.nquangit.corestra.flow.control.StepActionType.TRIGGER_FLOW, Map.of("flowId", "gone"))));
            steps.set(steps.size() - 1, steps.getLast().withConditionActionRules(List.of(retry)));
            manual.updateFlow(new FlowDefinition(flow.id(), flow.name(), flow.description(), true, steps, null, null, null));
            invokeRun(2);
        });
        waitIdle();
        SwingUtilities.invokeAndWait(() -> {
            String status = field("status", JTextField.class).getText();
            assertTrue(status.startsWith("FAILED at step " + manual.activeFlow().steps().size() + " · "), status);
        });
    }

    @Test void stopDoesNotHideAnActorThatHadFailedByItself() throws Exception {
        var bobSends = new CountDownLatch(1); var calls = new java.util.concurrent.atomic.AtomicInteger();
        SwingUtilities.invokeAndWait(() -> {
            twoLanes(); var flow = manual.activeFlow(); var steps = new ArrayList<>(flow.steps());
            var gone = new dev.nquangit.corestra.flow.control.StepConditionActionRule("r", "again", true, null, List.of(),
                    List.of(new dev.nquangit.corestra.flow.control.StepAction("a", "Gone", true, dev.nquangit.corestra.flow.control.StepActionType.TRIGGER_FLOW, Map.of("flowId", "gone"))));
            steps.set(0, steps.getFirst().withConditionActionRules(List.of(gone)));
            manual.updateFlow(new FlowDefinition(flow.id(), flow.name(), flow.description(), true, steps, null, null, null));
        });
        responder.set(r -> {
            if (calls.incrementAndGet() == 1) return ManualTestMessages.response("ok");
            bobSends.countDown();
            try { Thread.sleep(5_000); } catch (InterruptedException e) { Thread.currentThread().interrupt(); throw new RuntimeException("cancelled"); }
            return ManualTestMessages.response("late");
        });
        SwingUtilities.invokeAndWait(() -> { field("runMode", JComboBox.class).setSelectedIndex(0); invokeRun(2); });
        assertTrue(bobSends.await(5, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> field("runStop", JButton.class).doClick());
        waitIdle();
        SwingUtilities.invokeAndWait(() -> {
            String status = field("status", JTextField.class).getText();
            assertTrue(status.startsWith("Stopped. ") && status.contains(lane(0).name() + ": FAILED at step 1 · ") && !status.contains(lane(1).name() + ":"), status);
            assertEquals("1✓ failed", ((Map<ManualTestingPanel.LaneKey, ManualRunProgress>) field("progressByLane", Map.class)).get(new ManualTestingPanel.LaneKey(manual.activeFlow().id(), lane(0).id())).shortSummary());
        });
    }
}
