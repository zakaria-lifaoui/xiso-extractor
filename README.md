# XISO Extractor

Android app that extracts Xbox 360 ISO (XDVDFS / XISO) game images into a normal folder of files, right on your phone. No PC needed.

## How it works

- Reads the XDVDFS filesystem inside Xbox 360 ISO images and finds the correct data offset automatically
- Extracts every file with the original folder structure, streaming in small chunks so multi-GB games don't fill up memory

## Usage

1. Open the app and pick your game ISO
2. Pick an output folder
3. Tap **Extract** and watch the progress bar
4. Copy the whole extracted folder (all files, not just `default.xex`) to your USB drive
5. Add the folder in Aurora on your modded Xbox 360 and play

## Features

- Progress bar and file counter
- Cancel button
- Fast streaming extraction for large files
- Clear error messages
- English and Arabic labels

## Download

Grab the APK from the **Releases** section of this repo.

## Status

The extractor core is tested byte-for-byte against `extract-xiso` output on desktop ISOs. Real-hardware results are community-reported: if a game fails for you, please open an issue.

## Disclaimer

Not affiliated with Microsoft or Xbox. Extract only games you own.
