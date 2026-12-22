package dev.dbdesk;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.*;

/** Stores the data editor options in dbDesk.xml; only values that differ from the defaults are written. */
@State(name="DbDeskSettings",storages=@Storage("dbDesk.xml"))
public final class DeskSettings implements PersistentStateComponent<DeskOptions> {
    @Override public DeskOptions getState(){return DeskOptions.peek();}
    @Override public void loadState(DeskOptions state){DeskOptions.set(state);}

    /** Creating the service loads the saved state into {@link DeskOptions}. */
    static void load(){
        var app=ApplicationManager.getApplication();
        if(app!=null)app.getService(DeskSettings.class);
    }
}
