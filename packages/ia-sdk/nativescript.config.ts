import { NativeScriptConfig } from '@nativescript/core';
import * as fs from 'fs';
import * as path from 'path';

const envPath = path.resolve(__dirname, '.env');
const raw = fs.readFileSync(envPath, 'utf-8');
const env: Record<string, string> = {};
raw.split('\n').forEach((line) => {
  const [k, v] = line.split('=');
  if (k && v) env[k.trim()] = v.trim().replaceAll('"', '');
});

const SDK_LIBS = ['IAOrdering', 'IAPharmacy', 'IAIntegrations', 'IAPrescription'];

// CI's "native from branch" workflow sets IA_LOCAL_SPM_PATH to a locally-built
// XCFramework SwiftPM package (name "IASDK"); when present the app links those
// binaries instead of the released IA-SDK-iOS. Unset => normal released build.
const localSpmPath = process.env.IA_LOCAL_SPM_PATH;

export default {
  ios: {
    SPMPackages: [
      localSpmPath
        ? { name: 'IASDK', libs: SDK_LIBS, path: localSpmPath }
        : {
            name: 'IA-SDK-iOS',
            libs: SDK_LIBS,
            repositoryURL: 'https://github.com/ihreapotheken/IA-SDK-iOS',
            version: env.IOS_APPSDK_VERSION,
          },
    ],
  },
} as NativeScriptConfig;
