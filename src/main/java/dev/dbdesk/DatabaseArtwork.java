package dev.dbdesk;

import icons.DatabaseIcons;
import javax.swing.Icon;

/** Uses the host's themed icons when the optional Database Tools module is loaded. */
public final class DatabaseArtwork implements Artwork {
    public Icon icon(String key){
        return switch(key){
            case "sourceSettings" -> DatabaseIcons.ManageDataSources;
            case "disconnect" -> DatabaseIcons.KillDataSourceProcess;
            case "console" -> DatabaseIcons.ConsoleRun;
            case "editData" -> DatabaseIcons.EditData;
            case "schema" -> DatabaseIcons.Schema;
            case "folder" -> DatabaseIcons.ObjectGroup;
            case "serverFolder" -> DatabaseIcons.ServerObjGroup;
            case "table" -> DatabaseIcons.Table;
            case "rowKey" -> DatabaseIcons.ColGoldKey;
            case "rowField" -> DatabaseIcons.Col;
            case "required" -> DatabaseIcons.ColDot;
            case "requiredIndex" -> DatabaseIcons.ColDotIndex;
            case "indexed" -> DatabaseIcons.ColIndex;
            case "rowForeign" -> DatabaseIcons.ColBlueKey;
            case "foreignDot" -> DatabaseIcons.ColBlueKeyDot;
            case "foreignIndex" -> DatabaseIcons.ColBlueKeyIndex;
            case "foreignDotIndex" -> DatabaseIcons.ColBlueKeyDotIndex;
            case "key" -> DatabaseIcons.GoldKey;
            case "unique" -> DatabaseIcons.GoldKeyAlt;
            case "fk" -> DatabaseIcons.BlueKey;
            case "check" -> DatabaseIcons.CheckConstraint;
            case "index" -> DatabaseIcons.Index;
            case "uniqueIndex" -> DatabaseIcons.IndexUnique;
            case "commit" -> DatabaseIcons.Commit;
            case "rollback" -> DatabaseIcons.RollbackDB;
            case "plan" -> DatabaseIcons.ConsoleShowPlan;
            case "materializedView" -> DatabaseIcons.MaterializedView;
            case "virtualView" -> DatabaseIcons.VirtualView;
            case "operator" -> DatabaseIcons.Operator;
            case "sequence" -> DatabaseIcons.Sequence;
            case "collation" -> DatabaseIcons.Collation;
            case "role" -> DatabaseIcons.Role;
            case "user" -> DatabaseIcons.User;
            default -> null;
        };
    }
}
