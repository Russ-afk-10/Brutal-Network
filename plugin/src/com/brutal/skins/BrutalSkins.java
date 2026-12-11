package com.brutal.skins;
import org.bukkit.*; import org.bukkit.entity.Player; import org.bukkit.inventory.ItemStack; import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType; import org.bukkit.plugin.java.JavaPlugin;
import java.io.File; import java.nio.file.*; import java.util.*;
public class BrutalSkins extends JavaPlugin {
  private final Map<String,NamespacedKey> skins=new HashMap<>(); private final Map<String,NamespacedKey> equips=new HashMap<>(); private boolean equipBroken=false;
  private NamespacedKey idKey, idKey2; private long lastDbg=0;
  @Override public void onEnable(){
    idKey=NamespacedKey.fromString("brutalelements:element"); idKey2=NamespacedKey.fromString("brutalelements:brutalitem");
    try{ File dir=getDataFolder(); dir.mkdirs(); Path f=dir.toPath().resolve("skins.txt");
      if(!Files.exists(f)) Files.writeString(f,"# BrutalElements item id = resource pack model\n# spaces only, one per line\ninferno_blade = brutal:inferno_blade\n");
      for(String line:Files.readAllLines(f)){ line=line.trim(); if(line.isEmpty()||line.startsWith("#")||!line.contains("="))continue;
        String[] p=line.split("=",2); String[] q=p[1].split("\\|"); NamespacedKey k=NamespacedKey.fromString(q[0].trim()); if(k!=null) skins.put(p[0].trim(),k); if(q.length>1){ NamespacedKey e=NamespacedKey.fromString(q[1].trim()); if(e!=null) equips.put(p[0].trim(),e);}} 
    }catch(Exception e){ getLogger().warning("skins.txt error: "+e); }
    getLogger().info("Loaded "+skins.size()+" custom skin(s)");
    Bukkit.getScheduler().runTaskTimer(this,this::scan,40L,40L);
  }
  private static org.bukkit.inventory.EquipmentSlot slotFor(String mat){
    if(mat.endsWith("_BOOTS")) return org.bukkit.inventory.EquipmentSlot.FEET;
    if(mat.endsWith("_LEGGINGS")) return org.bukkit.inventory.EquipmentSlot.LEGS;
    if(mat.endsWith("_CHESTPLATE")||mat.equals("ELYTRA")) return org.bukkit.inventory.EquipmentSlot.CHEST;
    if(mat.endsWith("_HELMET")) return org.bukkit.inventory.EquipmentSlot.HEAD;
    return null; }
  private void scan(){
    for(Player pl:Bukkit.getOnlinePlayers()){
      for(ItemStack it:pl.getInventory().getContents()){
        if(it==null||!it.hasItemMeta())continue;
        ItemMeta m=it.getItemMeta();
        if(!m.getPersistentDataContainer().getKeys().isEmpty() && System.currentTimeMillis()-lastDbg>600000){ lastDbg=System.currentTimeMillis(); getLogger().info("[debug] "+pl.getName()+" "+it.getType()+" keys="+m.getPersistentDataContainer().getKeys()+" model="+m.getItemModel()); }
        String id=null; try{ id=m.getPersistentDataContainer().get(idKey,PersistentDataType.STRING); if(id==null) id=m.getPersistentDataContainer().get(idKey2,PersistentDataType.STRING);}catch(Exception e){ getLogger().warning("id read failed: "+e); }
        if(id==null)continue; NamespacedKey want=skins.get(id); if(want==null)continue;
        NamespacedKey eq=equips.get(id);
        if(eq!=null && !equipBroken){ try{ org.bukkit.inventory.meta.components.EquippableComponent c=m.getEquippable(); org.bukkit.inventory.EquipmentSlot slot=slotFor(it.getType().name()); if(!eq.equals(c.getModel()) || (slot!=null && c.getSlot()!=slot)){ c.setModel(eq); if(slot!=null) c.setSlot(slot); m.setEquippable(c); it.setItemMeta(m); m=it.getItemMeta(); getLogger().info("Applied worn look "+eq+" to "+pl.getName()+"'s "+id);} }catch(Throwable t){ equipBroken=true; getLogger().warning("Worn-look not supported: "+t); } }
        if(!want.equals(m.getItemModel())){ m.setItemModel(want); boolean ok=it.setItemMeta(m); getLogger().info("Applied skin "+want+" to "+pl.getName()+"'s "+id+" ok="+ok+" now="+(it.getItemMeta()==null?null:it.getItemMeta().getItemModel()));} 
      }
    }
  }
}
