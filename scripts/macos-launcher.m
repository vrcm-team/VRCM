// 使用当前 macOS SDK 链接，沿用 Compose 生成的 jpackage 配置和内置运行时。
#import <Foundation/Foundation.h>

// OpenJDK 21 src/java.base/share/native/libjli/java.h（JDK 不分发该头文件）。
extern int JLI_Launch(int, char **, int, const char **, int, const char **,
                      const char *, const char *, const char *, const char *,
                      unsigned char, unsigned char, unsigned char, int);

static int launch(int count, char **args) {
    return JLI_Launch(count, args, 0, NULL, 0, NULL, "", "", args[0], "java", 0, 0, 0, 0);
}

int main(int argc, char **argv) {
    // macOS 的 libjli 在新线程再次进入 main，传入的参数已包含 JVM 选项。
    static BOOL configured = NO;
    if (configured) return launch(argc, argv);
    @autoreleasepool {
        NSString *exe = NSBundle.mainBundle.executablePath;
        NSString *app = [[exe stringByDeletingLastPathComponent]
                         stringByDeletingLastPathComponent];
        NSString *dir = [app stringByAppendingPathComponent:@"app"];
        NSString *cfg = [[dir stringByAppendingPathComponent:exe.lastPathComponent]
                         stringByAppendingPathExtension:@"cfg"];
        NSError *error = nil;
        NSString *config = [NSString stringWithContentsOfFile:cfg encoding:NSUTF8StringEncoding error:&error];
        if (!config) {
            NSLog(@"%@", error);
            return EXIT_FAILURE;
        }

        NSMutableArray<NSString *> *options = [NSMutableArray array];
        NSMutableArray<NSString *> *classpath = [NSMutableArray array];
        NSString *mainClass = nil;
        for (NSString *line in [config componentsSeparatedByCharactersInSet:NSCharacterSet.newlineCharacterSet]) {
            if (!line.length || [line hasPrefix:@"["] || [line hasPrefix:@"#"]) continue;
            NSRange separator = [line rangeOfString:@"="];
            if (separator.location == NSNotFound) return EXIT_FAILURE;
            NSString *key = [line substringToIndex:separator.location];
            NSString *value = [[line substringFromIndex:NSMaxRange(separator)]
                               stringByReplacingOccurrencesOfString:@"$APPDIR" withString:dir];
            if ([key isEqual:@"app.classpath"]) [classpath addObject:value];
            else if ([key isEqual:@"app.mainclass"]) mainClass = value;
            else if ([key isEqual:@"java-options"]) [options addObject:value];
            else {
                NSLog(@"Unsupported jpackage key: %@", key);
                return EXIT_FAILURE;
            }
        }
        if (!mainClass.length || !classpath.count) return EXIT_FAILURE;
        [options addObject:[@"-Djpackage.app-path=" stringByAppendingString:exe]];
        [options addObjectsFromArray:@[@"-classpath", [classpath componentsJoinedByString:@":"], mainClass]];

        char **args = calloc(argc + options.count + 1, sizeof(char *));
        if (!args) return EXIT_FAILURE;
        int count = 0;
        args[count++] = argv[0];
        for (NSString *option in options) args[count++] = (char *)option.UTF8String;
        for (int i = 1; i < argc; i++) args[count++] = argv[i];
        configured = YES;
        return launch(count, args);
    }
}
