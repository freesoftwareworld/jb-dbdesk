package dev.dbdesk;

import javax.swing.JTree;
import javax.swing.tree.TreePath;

final class TreeRowHit {
    private TreeRowHit(){}

    // Include the space after the label, but leave the disclosure arrow to the tree UI.
    static TreePath at(JTree tree,int x,int y){
        var path=tree.getClosestPathForLocation(x,y);
        var bounds=path==null?null:tree.getPathBounds(path);
        if(bounds==null || y<bounds.y || y>=bounds.y+bounds.height || x<0 || x>=tree.getWidth())return null;
        if(tree.getComponentOrientation().isLeftToRight()?x<bounds.x:x>=bounds.x+bounds.width)return null;
        return path;
    }
}
