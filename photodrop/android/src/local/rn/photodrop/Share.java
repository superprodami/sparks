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
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.crypto.*;
import javax.crypto.spec.*;
import java.security.SecureRandom;

public class Share extends Activity {
  String test;
  TextView label;
  SecretKeySpec key;
  final SecureRandom random=new SecureRandom();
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
        runOnUiThread(()->label.setText("未能复制到电脑\n"+e.getMessage()+"\n请确认电脑已登录，且双方在同一网络或已开启蓝牙"));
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
  static class Link{
    final Closeable owner;final DataInputStream in;final OutputStream out;
    byte[] info,challenge;String address;
    Link(Closeable owner,InputStream in,OutputStream out){this.owner=owner;this.in=new DataInputStream(in);this.out=out;}
    void close(){try{owner.close();}catch(IOException e){android.util.Log.w("PhotoDrop","close",e);}}
  }
  // A valid reply proves the other side holds the pairing key, so a stale address cannot reach a stranger.
  Link greet(Link l)throws Exception{
    byte[] nonce=new byte[16];random.nextBytes(nonce);l.out.write(nonce);l.out.flush();
    l.info=read(l.in,22,nonce);l.challenge=Arrays.copyOf(l.info,16);
    return l;
  }
  // Try every address over every Wi-Fi link at once and keep the first that answers.
  Link direct(List<String> addresses,int wait)throws InterruptedException{
    List<Network> nets=new ArrayList<>();
    ConnectivityManager cm=getSystemService(ConnectivityManager.class);
    for(Network net:cm.getAllNetworks()){
      NetworkCapabilities cap=cm.getNetworkCapabilities(net);
      if(cap!=null&&cap.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)&&!cap.hasTransport(NetworkCapabilities.TRANSPORT_VPN))nets.add(net);
    }
    nets.add(null); // When the PC joins this phone's hotspot, Android exposes no Network object for that link.
    if(addresses.isEmpty())return null;
    Link none=new Link(null,null,null);
    AtomicReference<Link> winner=new AtomicReference<>();
    AtomicInteger left=new AtomicInteger(nets.size()*addresses.size());
    CountDownLatch done=new CountDownLatch(1);
    for(String address:addresses)for(Network net:nets)new Thread(()->{
      Socket s=new Socket();
      try{
        int colon=address.lastIndexOf(':');
        if(net!=null)net.bindSocket(s);
        s.setTcpNoDelay(true);s.setSoTimeout(wait);
        s.connect(new InetSocketAddress(address.substring(0,colon),Integer.parseInt(address.substring(colon+1))),wait);
        Link l=greet(new Link(s,s.getInputStream(),s.getOutputStream()));
        l.address=address;s.setSoTimeout(60000);
        if(winner.compareAndSet(null,l))done.countDown();else s.close();
      }catch(Exception e){
        try{s.close();}catch(IOException close){e.addSuppressed(close);}
        android.util.Log.i("PhotoDrop","No answer from "+address+": "+e.getMessage());
        if(left.decrementAndGet()==0)done.countDown();
      }
    }).start();
    done.await(wait,TimeUnit.MILLISECONDS);
    winner.compareAndSet(null,none);
    return winner.get()==none?null:winner.get();
  }
  Link bluetooth()throws Exception{
    BluetoothAdapter a=getSystemService(BluetoothManager.class).getAdapter();
    if(!a.isEnabled())throw new IOException("Wi-Fi 上没有找到电脑，请开启蓝牙");
    String mac=getSharedPreferences("local",0).getString("mac","");
    if(!BluetoothAdapter.checkBluetoothAddress(mac))throw new IOException("尚未与电脑配对，请先运行 install.ps1");
    BluetoothSocket bt=a.getRemoteDevice(mac).createInsecureRfcommSocketToServiceRecord(UUID.fromString("7ce771fe-ef87-43c5-86e3-87fb05ec003e"));
    try{bt.connect();return greet(new Link(bt,bt.getInputStream(),bt.getOutputStream()));}
    catch(Exception e){bt.close();throw e;}
  }
  // Recent PC addresses, newest first, so home, office and hotspot each skip the slow Bluetooth lookup.
  List<String> known(){
    String saved=getSharedPreferences("local",0).getString("addresses","");
    return saved.isEmpty()?new ArrayList<>():new ArrayList<>(Arrays.asList(saved.split(",")));
  }
  void remember(String address){
    List<String> all=known();all.remove(address);all.add(0,address);
    getSharedPreferences("local",0).edit().putString("addresses",String.join(",",all.subList(0,Math.min(5,all.size())))).apply();
  }
  String send(byte[] bytes)throws Exception{
    long start=android.os.SystemClock.elapsedRealtime();
    Link link=test==null||test.equals("wifi")?direct(known(),1000):null;
    if(link==null){
      runOnUiThread(()->label.setText("正在通过蓝牙查找电脑…"));
      link=bluetooth();
      int port=((link.info[20]&255)<<8)|(link.info[21]&255);
      if(port!=0&&!"bt".equals(test)){
        String address=InetAddress.getByAddress(Arrays.copyOfRange(link.info,16,20)).getHostAddress()+":"+port;
        Link fast=direct(Collections.singletonList(address),1600);
        if(fast!=null){link.close();link=fast;}
      }
    }
    final Link l=link;String path=l.address==null?"蓝牙":"Wi-Fi";
    if(l.address!=null)remember(l.address);
    long connected=android.os.SystemClock.elapsedRealtime();
    Timer timer=new Timer(true);
    timer.schedule(new TimerTask(){public void run(){l.close();}},240000);
    try{
      runOnUiThread(()->label.setText("正在通过 "+path+" 发送…"));
      l.out.write(seal(new byte[]{0},l.challenge));
      byte[] aad=Arrays.copyOf(l.challenge,17);aad[16]=1;
      byte[] data=seal(bytes,aad);
      DataOutputStream output=new DataOutputStream(l.out);
      output.writeInt(data.length);
      for(int offset=0;offset<data.length;offset+=32768)output.write(data,offset,Math.min(32768,data.length-offset));
      output.flush();aad[16]=2;
      if(read(l.in,1,aad)[0]!=1)throw new IOException("电脑未确认");
      android.util.Log.i("PhotoDrop",path+" connect "+(connected-start)+" ms, send "+(android.os.SystemClock.elapsedRealtime()-connected)+" ms");
      return path;
    }finally{timer.cancel();l.close();}
  }
}
