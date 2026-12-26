package br.app.aion;

import android.content.*;
import android.database.*;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

public final class UpdatePackage extends ContentProvider {
    static File file(Context c){return new File(c.getCacheDir(),"galaxy-update.apk");}
    static Uri uri(Context c){return Uri.parse("content://"+c.getPackageName()+".update/galaxy-update.apk");}
    static final String MIME="application/vnd.android.package-archive";
    public boolean onCreate(){return true;}
    private File checked(Uri u){
        if(!uri(getContext()).equals(u))throw new SecurityException();
        return file(getContext());
    }
    public String getType(Uri u){checked(u);return MIME;}
    public ParcelFileDescriptor openFile(Uri u,String mode)throws FileNotFoundException{
        if(!"r".equals(mode))throw new SecurityException();
        return ParcelFileDescriptor.open(checked(u),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    public Cursor query(Uri u,String[] projection,String selection,String[] args,String sort){
        File f=checked(u);
        String[] cols=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
        MatrixCursor c=new MatrixCursor(cols);
        MatrixCursor.RowBuilder row=c.newRow();
        for(String k:cols){
            if(OpenableColumns.DISPLAY_NAME.equals(k))row.add(f.getName());
            else if(OpenableColumns.SIZE.equals(k))row.add(f.length());
            else row.add(null);
        }
        return c;
    }
    public Uri insert(Uri u,ContentValues v){throw new SecurityException();}
    public int update(Uri u,ContentValues v,String s,String[] a){throw new SecurityException();}
    public int delete(Uri u,String s,String[] a){throw new SecurityException();}
}
