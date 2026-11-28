import ai.onnxruntime.*;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Map;

public class ProbeClashOnnx {
    public static void main(String[] args) throws Exception {
        var env = OrtEnvironment.getEnvironment();
        try (var options = new OrtSession.SessionOptions()) {
            options.setIntraOpNumThreads(2);
            try (var session = env.createSession(args[0], options)) {
                System.out.println(session.getInputInfo());
                System.out.println(session.getOutputInfo());
                String input = session.getInputNames().iterator().next();
                var tensorInfo = (TensorInfo) session.getInputInfo().get(input).getInfo();
                long[] shape = tensorInfo.getShape();
                shape[0] = 1;
                int bytes = (int) Arrays.stream(shape).reduce(1, (a,b) -> a*b);
                ByteBuffer src = ByteBuffer.allocateDirect(bytes);
                if (args.length > 1) {
                    byte[] pixels = java.nio.file.Files.readAllBytes(Path.of(args[1]));
                    if (pixels.length != bytes) throw new IllegalArgumentException("Input size");
                    src.put(pixels);
                    src.rewind();
                }
                try (var tensor = OnnxTensor.createTensor(env, src, shape, OnnxJavaType.UINT8)) {
                    long start = System.nanoTime();
                    try (var result = session.run(Map.of(input, tensor))) {
                        var output = (OnnxTensor) result.get(0);
                        System.out.println(output.getInfo());
                        var scores = output.getFloatBuffer();
                        System.out.println("Inference ms: "+(System.nanoTime()-start)/1e6);
                        if (args.length > 2) {
                            try (var out = new java.io.DataOutputStream(
                                    new java.io.BufferedOutputStream(java.nio.file.Files.newOutputStream(Path.of(args[2]))))) {
                                while (scores.hasRemaining()) out.writeFloat(scores.get());
                            }
                        }
                    }
                }
            }
        }
    }
}
