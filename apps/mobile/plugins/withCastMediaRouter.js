const { withProjectBuildGradle } = require('expo/config-plugins');
const marker = '// Velaris Cast MediaRouter compatibility';
module.exports = function withCastMediaRouter(config) {
  return withProjectBuildGradle(config, config => {
    if (config.modResults.language !== 'groovy') throw new Error('Velaris MediaRouter pin requires Groovy Gradle');
    if (!config.modResults.contents.includes(marker)) {
      config.modResults.contents += '\n' + marker + '\n' +
        'allprojects {\n' +
        '    configurations.configureEach {\n' +
        '        resolutionStrategy.force("androidx.mediarouter:mediarouter:1.8.1",\n' +
        '            "com.google.android.gms:play-services-cast-framework:22.1.0",\n' +
        '            "com.google.android.gms:play-services-cast:22.1.0")\n' +
        '    }\n' +
        '}\n';
    }
    return config;
  });
};
