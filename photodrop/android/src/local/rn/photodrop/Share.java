package local.rn.photodrop;
import android.app.*;
import android.bluetooth.*;
import android.content.*;
import android.net.*;
import android.os.Bundle;
import android.widget.*;
import android.graphics.Bitmap;
import java.io.*;
import java.net.*;
import java.util.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import java.security.SecureRandom;

public class Share extends Activity {
  String test;
  TextView label;
  SecretKeySpec key;
  final SecureRandom random=new SecureRandom();
  BluetoothSocket bt;
  @Override protected void onCreate(Bundle b){
    super.onCreate(b);
    if(this instanceof Setup && test==null)return;
    label=new TextView(this);label.setTextSize(17);label.setPadding(64,52,64,52);label.setText("正在连接电脑…");setContentView(label);
    if(checkSelfPermission("android.permission.BLUETOOTH_CONNECT")!=0)
      requestPermissions(new String[]{"android.permission.BLUETOOTH_CONNECT"},1);
    else begin();
  }
  @Override public void onRequestPermissionsResult(int id,String[] p,int[] r){
    if(r.length>0 && r[0]==0)begin();else label.setText("需要允许连接附近的电脑");
  }
  void begin(){
    new Thread(()->{
      try{
        key=new SecretKeySpec(android.util.Base64.decode(getSharedPreferences("local",0).getString("secret",""),2),"AES");
        byte[] bytes=images();
        String mode=send(bytes);
        runOnUiThread(()->{Toast.makeText(this,"已复制到电脑 · "+mode,Toast.LENGTH_SHORT).show();finish();});
      }catch(Exception e){
        android.util.Log.e("PhotoDrop","Transfer failed",e);
        runOnUiThread(()->label.setText("未能复制到电脑\n"+e.getMessage()+"\n请确认电脑已登录且双方蓝牙已开启"));
      }
    }).start();
  }
  byte[] images()throws Exception{
    ByteArrayOutputStream buf=new ByteArrayOutputStream();
    DataOutputStream out=new DataOutputStream(buf);
    if(test!=null){
      Bitmap bm=Bitmap.createBitmap(144,96,Bitmap.Config.ARGB_8888);
      bm.eraseColor(test.equals("bt")?0xff1459ab:0xff07846d);
      ByteArrayOutputStream sample=new ByteArrayOutputStream();
      bm.compress(Bitmap.CompressFormat.PNG,100,sample);
      out.writeInt(1);out.writeByte(1);out.writeInt(sample.size());sample.writeTo(out);
    }else{
      Intent i=getIntent();
      List<Uri> items=Intent.ACTION_SEND_MULTIPLE.equals(i.getAction())?i.getParcelableArrayListExtra(Intent.EXTRA_STREAM):Collections.singletonList((Uri)i.getParcelableExtra(Intent.EXTRA_STREAM));
      if(items==null||items.isEmpty()||items.size()>100)throw new IOException("请选择 1 至 100 张图片");
      out.writeInt(items.size());
      for(Uri uri:items){
        if(uri==null||!"content".equals(uri.getScheme()))throw new IOException("无效的图片地址");
        int kind=Arrays.asList("image/jpeg","image/png","image/webp","image/gif","image/heic","image/bmp","image/avif","image/heif").indexOf(getContentResolver().getType(uri));
        if(kind<0)throw new IOException("不支持的图片类型");
        try(InputStream src=getContentResolver().openInputStream(uri)){
          ByteArrayOutputStream file=new ByteArrayOutputStream();
          byte[] chunk=new byte[65536];int n;
          while((n=src.read(chunk))!=-1){
            if(buf.size()+file.size()+n+5>100*1024*1024)throw new IOException("一次最多分享 100 MB");
            file.write(chunk,0,n);
          }
          out.writeByte(kind);out.writeInt(file.size());file.writeTo(out);
        }
      }
    }
    return buf.toByteArray();
  }
  byte[] seal(byte[] plain,byte[] aad)throws Exception{
    Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.ENCRYPT_MODE,key);c.updateAAD(aad);
    ByteArrayOutputStream out=new ByteArrayOutputStream();out.write(c.getIV());out.write(c.doFinal(plain));return out.toByteArray();
  }
  byte[] read(DataInputStream in,int size,byte[] aad)throws Exception{
    byte[] iv=new byte[12],data=new byte[size+16];in.readFully(iv);in.readFully(data);
    Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
    c.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,iv));c.updateAAD(aad);return c.doFinal(data);
  }
  Socket wifi(byte[] info){
    int port=((info[20]&255)<<8)|(info[21]&255);
    if(port==0||"bt".equals(test))return null;
    ConnectivityManager cm=getSystemService(ConnectivityManager.class);
    for(Network net:cm.getAllNetworks()){
      NetworkCapabilities cap=cm.getNetworkCapabilities(net);
      if(cap==null||!cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)||cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN))continue;
      Socket s=connect(net,info,port);
      if(s!=null)return s;
    }
    // When the PC joins this phone's hotspot, Android exposes no Network object for that link.
    return connect(null,info,port);
  }
  Socket connect(Network net,byte[] info,int port){
    Socket s=new Socket();
    try{
      if(net!=null)net.bindSocket(s);
      s.connect(new InetSocketAddress(InetAddress.getByAddress(Arrays.copyOfRange(info,16,20)),port),1600);
      return s;
    }catch(IOException e){
      try{s.close();}catch(IOException close){e.addSuppressed(close);}
      android.util.Log.i("PhotoDrop","WiFi unavailable",e);
      return null;
    }
  }
  String send(byte[] bytes)throws Exception{
    BluetoothAdapter a=getSystemService(BluetoothManager.class).getAdapter();
    if(!a.isEnabled())throw new IOException("请开启蓝牙");
    String mac=getSharedPreferences("local",0).getString("mac","");
    if(!BluetoothAdapter.checkBluetoothAddress(mac))throw new IOException("尚未与电脑配对，请先运行 install.ps1");
    bt=a.getRemoteDevice(mac).createInsecureRfcommSocketToServiceRecord(UUID.fromString("7ce771fe-ef87-43c5-86e3-87fb05ec003e"));
    Timer timer=new Timer(true);
    timer.schedule(new TimerTask(){public void run(){try{bt.close();}catch(IOException e){android.util.Log.w("PhotoDrop","close",e);}}},240000);
    try(BluetoothSocket channel=bt){
      channel.connect();
      DataInputStream input=new DataInputStream(channel.getInputStream());
      OutputStream control=channel.getOutputStream();
      byte[] nonce=new byte[16];random.nextBytes(nonce);control.write(nonce);
      byte[] info=read(input,22,nonce),challenge=Arrays.copyOf(info,16);
      try(Socket s=wifi(info)){
        String path=s==null?"蓝牙":"Wi-Fi";
        runOnUiThread(()->label.setText("正在通过 "+path+" 发送…"));
        control.write(seal(new byte[]{(byte)(s==null?0:1)},challenge));
        DataOutputStream output=new DataOutputStream(s==null?control:s.getOutputStream());
        byte[] aad=Arrays.copyOf(challenge,17);aad[16]=1;
        byte[] data=seal(bytes,aad);
        output.writeInt(data.length);
        for(int offset=0;offset<data.length;offset+=32768)output.write(data,offset,Math.min(32768,data.length-offset));
        output.flush();aad[16]=2;
        if(read(input,1,aad)[0]!=1)throw new IOException("电脑未确认");
        return path;
      }
    }finally{timer.cancel();}
  }
}
