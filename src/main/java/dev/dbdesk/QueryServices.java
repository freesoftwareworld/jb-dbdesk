package dev.dbdesk;

import com.intellij.execution.filters.TextConsoleBuilderFactory;
import com.intellij.execution.services.*;
import com.intellij.execution.ui.ConsoleView;
import com.intellij.execution.ui.ConsoleViewContentType;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.wm.ToolWindowManager;
import com.intellij.ui.components.JBTabbedPane;
import javax.swing.*;
import java.awt.*;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

public final class QueryServices implements ServiceViewContributor<QueryServices.Session> {
    private static final Key<List<Session>> SESSIONS=Key.create("dev.dbdesk.services");
    static final class Session {
        private static final DateTimeFormatter TIME=DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
        /** Grey in every theme: the IDE's own colors for log times are hard to read on white. */
        private static final ConsoleViewContentType TIMES=new ConsoleViewContentType("DB_DESK_TIME",
            new com.intellij.openapi.editor.markup.TextAttributes(Ide.TIME,null,null,null,Font.PLAIN));
        final String label;
        final JPanel content=new JPanel(new BorderLayout());
        final Grid grid=new Grid();
        final FindBar findBar=new FindBar(grid);
        final JLabel summary=new JLabel();
        final JBTabbedPane tabs=new JBTabbedPane();
        final ConsoleView output;
        final Icon icon;
        Session(Project project,String label,Desk desk){
            icon=Ui.icon(desk.active.postgres()?"postgres":"sqlite");
            this.label=label;
            Runnable export=()->desk.export(grid,content);
            JPanel tools=Desk.bar();
            tools.add(Ui.tool(Desk.button("History",desk::history),"history","Query History"));
            tools.add(Ui.tool(Desk.button("Find",findBar::open),"search","Find in Result"));
            tools.add(Ui.tool(Desk.button("Export",export),"export","Export Data…"));
            summary.setForeground(Ui.muted());
            summary.setBorder(Ui.pad(0,10,0,0));
            tools.add(summary);
            var top=new JPanel(new BorderLayout());
            top.add(tools);
            top.setBorder(BorderFactory.createMatteBorder(0,0,1,0,Ui.line()));
            var view=Ui.scroll(grid);
            view.setRowHeaderView(grid.numbers());
            view.setCorner(JScrollPane.UPPER_LEFT_CORNER,Desk.corner());
            var rows=new JPanel(new BorderLayout());
            rows.add(findBar,BorderLayout.NORTH);
            rows.add(Pagination.overlay(desk,view));
            var result=new JPanel(new BorderLayout());
            result.add(top,BorderLayout.NORTH);
            result.add(rows);
            grid.onFilter=this::summarize;
            var menu=new DeskMenu();
            DeskMenu.copyItems(menu,grid);
            menu.add("Find…","search",findBar::open);
            Ide.shortcut(result,"Find",()->true,findBar::open);
            menu.add("Export Data…","export",export);
            menu.separator();
            menu.add("Data Editor Settings…","settings",()->DeskConfigurable.open(grid));
            menu.install(grid);
            output=TextConsoleBuilderFactory.getInstance().createBuilder(project).getConsole();
            tabs.setTabComponentInsets(null);
            tabs.addTab("Output",Ui.icon("console"),output.getComponent());
            tabs.addTab("Result",Ui.icon("table"),result);
            content.add(tabs);
            DeskMenu.commitKey(desk,content);
        }
        /** A line of the log: the statement with the time it started, or what came of it. */
        void log(String text,boolean error){
            output.print("["+LocalDateTime.now().format(TIME)+"] ",TIMES);
            output.print(text.strip()+"\n",error?ConsoleViewContentType.ERROR_OUTPUT:ConsoleViewContentType.NORMAL_OUTPUT);
        }
        void display(Db.Page page,long offset){
            grid.start=offset;
            grid.load(page);
            grid.hint("No rows");
            rows=page.rows().size();
            more=page.more();
            summarize();
            tabs.setSelectedIndex(page.names().isEmpty()?0:1);
        }
        private int rows;
        private boolean more;
        private void summarize(){
            if(!grid.allowed.isEmpty())grid.hint("All rows are hidden by the local filter");
            summary.setText(rows==0?"No rows":(grid.allowed.isEmpty()?"":grid.getRowCount()+" of ")+
                (grid.allowed.isEmpty()?"Rows ":"rows ")+(grid.start+1)+"–"+(grid.start+rows)+(more?", more available":""));
        }
        void dispose(){Disposer.dispose(output);}
    }
    static Runnable attach(Project project,Desk desk,String name){
        if(desk.target!=null)return ()->{};
        Session session=new Session(project,name,desk);
        desk.toggleResults.run();
        desk.repage=page->session.display(page,desk.offset);
        desk.log=session::log;
        desk.publish=page->{
            if(project.isDisposed())return;
            // A failure is told in the console itself; its log waits in the Output tab.
            if(page==null){session.tabs.setSelectedIndex(0);return;}
            session.display(page,desk.offset);
            var result=new ArrayList<>(project.getUserData(SESSIONS)==null?List.<Session>of():project.getUserData(SESSIONS));
            if(!result.contains(session)){
                result.add(session);
                reset(project,result);
            }
            if(desk.inline)return;
            SwingUtilities.invokeLater(()->{
                if(!project.isDisposed() && !desk.disposed)
                {
                    var manager=ServiceViewManager.getInstance(project);
                    var tool=ToolWindowManager.getInstance(project).getToolWindow(manager.getToolWindowId(QueryServices.class));
                    Runnable select=()->manager.select(session,QueryServices.class,true,false);
                    if(tool!=null)tool.show(select);else select.run();
                }
            });
        };
        return ()->{
            session.dispose();
            if(project.isDisposed())return;
            var sessions=project.getUserData(SESSIONS);
            if(sessions!=null && sessions.contains(session))reset(project,sessions.stream().filter(s->s!=session).toList());
        };
    }
    private static void reset(Project project,List<Session> sessions){
        project.putUserData(SESSIONS,List.copyOf(sessions));
        project.getMessageBus().syncPublisher(ServiceEventListener.TOPIC)
            .handle(ServiceEventListener.ServiceEvent.createResetEvent(QueryServices.class));
    }
    public ServiceViewDescriptor getViewDescriptor(Project project){
        return new SimpleServiceViewDescriptor("DB Desk",Ui.icon("folder"));
    }
    public List<Session> getServices(Project project){
        var sessions=project.getUserData(SESSIONS);
        return sessions==null?List.of():sessions;
    }
    public ServiceViewDescriptor getServiceDescriptor(Project project,Session session){
        return new SimpleServiceViewDescriptor(session.label,session.icon){
            public JComponent getContentComponent(){return session.content;}
        };
    }
}
