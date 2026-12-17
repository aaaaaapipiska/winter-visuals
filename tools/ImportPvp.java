import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.ZipFile;

// Run once from the project root with Java 21: java tools/ImportPvp.java
// Only known cosmetic files are read. Nothing from these ZIPs runs in the client.
class ImportPvp {
    static final Path OUTPUT = Path.of("src/main/resources/assets/snowless");
    static final String MC = "assets/minecraft/";
    static final String[] MATERIALS = {"diamond", "netherite"};
    static final List<String> PARTS = List.of("helmet","chestplate","leggings","boots");
    static final List<String> TOOLS = List.of("axe","pickaxe","shovel","hoe");

    static void put(String path, byte[] bytes) throws IOException {
        Path out = OUTPUT.resolve(path);
        Files.createDirectories(out.getParent());
        if (!Files.exists(out) || !Arrays.equals(bytes, Files.readAllBytes(out))) Files.write(out, bytes);
    }

    static byte[] read(ZipFile zip, String path) throws IOException {
        var entry = zip.getEntry(path);
        if (entry == null || entry.getSize() < 1 || entry.getSize() > 262144) throw new IOException(path);
        try (var in = zip.getInputStream(entry)) { return in.readAllBytes(); }
    }

    // Keep pixel boundaries, shading and alpha. The original pack still has teal icons
    // and purple netherite. Match them to its white diamond and charcoal sword sprites.
    static byte[] grey(byte[] bytes, String name) throws IOException {
        BufferedImage src = ImageIO.read(new ByteArrayInputStream(bytes));
        BufferedImage dst = new BufferedImage(src.getWidth(),src.getHeight(),BufferedImage.TYPE_INT_ARGB);
        for (int y=0;y<src.getHeight();y++) for (int x=0;x<src.getWidth();x++) {
            int p = src.getRGB(x,y);
            int l = (54 * (p >> 16 & 255) + 183 * (p >> 8 & 255) + 19 * (p & 255)) / 256;
            int value = name.startsWith("diamond") ? 104 + l * 151 / 218 :
                    name.startsWith("netherite") ? 8 + l * 53 / 110 : l * 125 / 100;
            dst.setRGB(x,y,(p & 0xff000000) | Math.min(255,value)*0x010101);
        }
        var result = new ByteArrayOutputStream();
        ImageIO.write(dst,"png",result);
        return result.toByteArray();
    }

    static void item(ZipFile zip, String root, String pack, String name, boolean hand) throws IOException {
        String id = pack+"_"+name;
        byte[] image = read(zip,root+"textures/item/"+name+".png");
        if (pack.equals("grey") && !name.endsWith("_sword") && !name.equals("golden_apple")
                && !name.equals("totem_of_undying")) image = grey(image,name);
        put("textures/item/"+pack+"/"+name+".png",image);
        String parent = hand ? "minecraft:item/handheld" : "minecraft:item/generated";
        if (pack.equals("grey")) parent = hand ? "snowless:item/grey_handheld" : "snowless:item/grey_generated";
        if (pack.equals("piglet") && name.equals("totem_of_undying")) parent = "snowless:item/piglet_smaller_util";
        put("models/item/"+id+".json",("""
                {
                  "parent": "%s",
                  "textures": {
                    "layer0": "snowless:item/%s/%s"
                  }
                }
                """).formatted(parent,pack,name).getBytes());
        put("items/"+id+".json",("""
                {
                  "model": {
                    "type": "minecraft:model",
                    "model": "snowless:item/%s"
                  }
                }
                """).formatted(id).getBytes());
    }

    static void pack(String file, String pack) throws IOException {
        try (ZipFile zip = new ZipFile("models_in/"+file)) {
            String root = zip.stream().map(e->e.getName()).filter(n->n.endsWith(MC+"textures/item/diamond_sword.png"))
                    .findFirst().orElseThrow().split("textures/item/")[0];
            boolean grey = pack.equals("grey");
            if (grey) {
                put("models/item/grey_generated.json",read(zip,root+"models/item/generated.json"));
                put("models/item/grey_handheld.json",new String(read(zip,root+"models/item/handheld.json"))
                        .replace("\"item/generated\"","\"snowless:item/grey_generated\"").getBytes());
                put("grey-pvp-terms.txt",read(zip,"TERMS_OF_USE.txt"));
                for (String sprite : List.of("hotbar","hotbar_selection","hotbar_offhand_left","hotbar_offhand_right",
                        "food_full","food_half","food_empty","heart/full","heart/half","heart/container",
                        "heart/full_blinking","heart/half_blinking","heart/container_blinking")) {
                    String path = "textures/gui/sprites/hud/"+sprite+".png";
                    put(path,read(zip,root+path));
                }
            }
            if (pack.equals("piglet")) put("models/item/piglet_smaller_util.json",read(zip,root+"models/item/smaller_util.json"));
            item(zip,root,pack,"golden_apple",false);
            item(zip,root,pack,"totem_of_undying",false);
            if (!pack.equals("piglet")) item(zip,root,pack,"ender_pearl",false);
            for (String material : MATERIALS) {
                for (String part : PARTS) item(zip,root,pack,material+"_"+part,false);
                for (String tool : TOOLS) item(zip,root,pack,material+"_"+tool,true);
                String id = pack+"_"+material;
                for (int i=1;i<=2;i++) {
                    byte[] image = read(zip,root+"textures/models/armor/"+material+"_layer_"+i+".png");
                    if (grey && material.equals("netherite")) image = grey(image,material);
                    put("textures/entity/equipment/"+(i==1?"humanoid":"humanoid_leggings")+"/"+id+".png",image);
                }
                put("equipment/"+id+".json",("""
                        {
                          "layers": {
                            "humanoid": [
                              {
                                "texture": "snowless:%s"
                              }
                            ],
                            "humanoid_leggings": [
                              {
                                "texture": "snowless:%s"
                              }
                            ]
                          }
                        }
                        """).formatted(id,id).getBytes());
            }
            for (String material : pack.equals("piglet") ? MATERIALS :
                    new String[]{"diamond","netherite","golden","wooden","stone","iron"}) {
                item(zip,root,pack,material+"_sword",true);
            }
        }
    }

    public static void main(String[] args) throws IOException {
        pack("armor/grey-pvp.zip","grey");
        pack("piglet-pvp.zip","piglet");
        pack("pvp-txt-pasikk-1-19-2.zip","pasikk");
        try (ZipFile zip = new ZipFile("models_in/relaxingcritsound-1-21-11.zip")) {
            for (int i=1;i<=5;i++) {
                String path = "sounds/entity/player/attack/crit_relax"+i+".ogg";
                put(path,read(zip,MC+path));
            }
        }
    }
}
