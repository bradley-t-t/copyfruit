import services.guides.GuideService;

import java.nio.file.Path;

/// Builds the setup guide from the program itself. `./gradlew guide` runs it.
public final class Guide {
    private Guide() {
    }

    public static void main(String[] args) throws Exception {
        try {
            new GuideService(Path.of("")).build(Path.of(args[0]));
        } catch (GuideService.GuideException e) {
            System.err.println(e.getMessage());
            System.exit(1);
        } catch (Exception e) {
            e.printStackTrace();
            System.exit(1);
        }
        // Every way out exits, because the thread that draws windows would keep the program running.
        System.exit(0);
    }
}
