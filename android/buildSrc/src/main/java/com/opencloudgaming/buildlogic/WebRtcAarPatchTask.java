package com.opencloudgaming.buildlogic;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;
import org.gradle.api.DefaultTask;
import org.gradle.api.file.RegularFileProperty;
import org.gradle.api.tasks.InputFile;
import org.gradle.api.tasks.OutputFile;
import org.gradle.api.tasks.PathSensitive;
import org.gradle.api.tasks.PathSensitivity;
import org.gradle.api.tasks.TaskAction;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;
import org.objectweb.asm.ClassWriter;

/**
 * Applies the WebRTC audio and texture adjustments (the same class visitors the app module applies through
 * AGP instrumentation) to a copy of the WebRTC AAR, computing stack-map frames here. CreteOS embeds the
 * `:engine` library; its app also rewrites classes for Hilt, and AGP 9 could not resolve Hilt's generated
 * classes once a dependency-scope transform was added. A pre-patched AAR needs no transform in the consumer.
 */
public abstract class WebRtcAarPatchTask extends DefaultTask {
    @InputFile
    @PathSensitive(PathSensitivity.NONE)
    public abstract RegularFileProperty getSourceAar();

    @OutputFile
    public abstract RegularFileProperty getPatchedAar();

    private static final Set<String> AUDIO = Set.of(
            WebRtcAudioGuard.CLASS_NAME, WebRtcPlaybackGuard.CLASS_NAME, WebRtcPlaybackGuard.THREAD_NAME);
    private static final Set<String> TEXTURE = Set.of(
            WebRtcTextureDelivery.TEXTURE_HELPER, WebRtcTextureDelivery.EGL_THREAD,
            WebRtcTextureDelivery.EGL14_CONNECTION, WebRtcTextureDelivery.DECODER);

    @TaskAction
    public void patch() throws IOException {
        File source = getSourceAar().get().getAsFile();
        File output = getPatchedAar().get().getAsFile();
        output.getParentFile().mkdirs();
        int patched = 0;
        try (ZipFile aar = new ZipFile(source);
             ZipOutputStream out = new ZipOutputStream(new FileOutputStream(output))) {
            var entries = aar.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                byte[] bytes;
                try (InputStream in = aar.getInputStream(entry)) { bytes = in.readAllBytes(); }
                if (entry.getName().equals("classes.jar")) {
                    Patched result = patchClasses(bytes);
                    bytes = result.jar;
                    patched = result.count;
                }
                out.putNextEntry(new ZipEntry(entry.getName()));
                out.write(bytes);
                out.closeEntry();
            }
        }
        if (patched != AUDIO.size() + TEXTURE.size()) {
            throw new IllegalStateException("WebRTC patch matched " + patched + " of " + (AUDIO.size() + TEXTURE.size())
                    + " classes; update the visitors for this WebRTC version.");
        }
    }

    private record Patched(byte[] jar, int count) {}

    private static Patched patchClasses(byte[] jar) throws IOException {
        Map<String, byte[]> classes = new HashMap<>();
        Map<String, byte[]> others = new java.util.LinkedHashMap<>();
        try (ZipInputStream in = new ZipInputStream(new ByteArrayInputStream(jar))) {
            ZipEntry entry;
            while ((entry = in.getNextEntry()) != null) {
                byte[] data = in.readAllBytes();
                if (entry.getName().endsWith(".class")) {
                    classes.put(entry.getName().substring(0, entry.getName().length() - 6), data);
                } else {
                    others.put(entry.getName(), data);
                }
            }
        }
        Map<String, String> supers = new HashMap<>();
        for (Map.Entry<String, byte[]> c : classes.entrySet()) {
            supers.put(c.getKey(), new ClassReader(c.getValue()).getSuperName());
        }
        int count = 0;
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        try (ZipOutputStream out = new ZipOutputStream(buffer)) {
            for (Map.Entry<String, byte[]> c : classes.entrySet()) {
                String name = c.getKey();
                byte[] data = c.getValue();
                if (AUDIO.contains(name) || TEXTURE.contains(name)) {
                    ClassReader reader = new ClassReader(data);
                    ClassWriter writer = new ClassWriter(reader, ClassWriter.COMPUTE_FRAMES) {
                        @Override
                        protected String getCommonSuperClass(String a, String b) {
                            java.util.Set<String> chain = new java.util.HashSet<>();
                            for (String t = a; t != null; t = supers.get(t)) chain.add(t);
                            for (String t = b; t != null; t = supers.get(t)) if (chain.contains(t)) return t;
                            return "java/lang/Object";
                        }
                    };
                    ClassVisitor visitor;
                    if (name.equals(WebRtcAudioGuard.CLASS_NAME)) visitor = new WebRtcAudioGuard(writer);
                    else if (AUDIO.contains(name)) visitor = new WebRtcPlaybackGuard(writer);
                    else visitor = new WebRtcTextureDelivery(writer, name);
                    reader.accept(visitor, ClassReader.SKIP_FRAMES);
                    data = writer.toByteArray();
                    count++;
                }
                out.putNextEntry(new ZipEntry(name + ".class"));
                out.write(data);
                out.closeEntry();
            }
            for (Map.Entry<String, byte[]> o : others.entrySet()) {
                out.putNextEntry(new ZipEntry(o.getKey()));
                out.write(o.getValue());
                out.closeEntry();
            }
        }
        return new Patched(buffer.toByteArray(), count);
    }
}
