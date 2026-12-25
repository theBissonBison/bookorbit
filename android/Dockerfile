# Everything needed to build the Android app, so nothing has to be installed on the computer itself.
# Build the image once:   docker build -t perigee-build android
# Then build the app:     see README.md, "Building"
FROM eclipse-temurin:21-jdk-jammy

ARG TOOLS=commandlinetools-linux-13114758_latest.zip
ARG TOOLS_SHA256=7ec965280a073311c339e571cd5de778b9975026cfcbe79f2b1cdcb1e15317ee
# Set to 1 to add the emulator that the end-to-end tests use. It needs /dev/kvm and about 6 GB more space.
ARG EMULATOR=0

RUN apt-get update && apt-get install -y --no-install-recommends unzip git python3 python3-pil ffmpeg && rm -rf /var/lib/apt/lists/*
ENV ANDROID_HOME=/sdk GRADLE_USER_HOME=/gradle HOME=/work
ENV PATH=/sdk/cmdline-tools/latest/bin:/sdk/platform-tools:/sdk/emulator:/opt/java/openjdk/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin
RUN curl -fsSL -o /tmp/tools.zip "https://dl.google.com/android/repository/$TOOLS" \
 && echo "$TOOLS_SHA256  /tmp/tools.zip" | sha256sum -c - \
 && mkdir -p /sdk/cmdline-tools && cd /sdk/cmdline-tools && unzip -q /tmp/tools.zip && mv cmdline-tools latest && rm /tmp/tools.zip \
 && (yes | sdkmanager --licenses >/dev/null) \
 && sdkmanager "platform-tools" "platforms;android-37.1" "build-tools;36.0.0" >/dev/null
RUN if [ "$EMULATOR" = 1 ]; then \
      apt-get update && apt-get install -y --no-install-recommends libx11-6 libxcb1 libxcb-cursor0 libpulse0 libnss3 libgl1 libglib2.0-0 libxkbfile1 libxcomposite1 libxcursor1 libxi6 libxtst6 libxdamage1 libasound2 libdbus-1-3 libsm6 libice6 \
      && rm -rf /var/lib/apt/lists/* && sdkmanager "emulator" "system-images;android-35;google_apis;x86_64" >/dev/null; \
    fi
RUN mkdir -p /work /gradle /repo && chmod 777 /work /gradle && chmod -R a+rwX /sdk
WORKDIR /repo/android
