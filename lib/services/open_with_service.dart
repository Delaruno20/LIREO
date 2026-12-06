import 'dart:io';

import 'package:flutter/services.dart';

/// Fichiers reçus via « Ouvrir avec » / « Partager » (Android).
///
/// Le côté natif copie chaque document dans le cache de l'application et
/// transmet son chemin ; l'appelant doit supprimer ces copies après import.
abstract final class OpenWithService {
  static const _channel = MethodChannel('lireo/open_with');

  /// Écoute les fichiers reçus pendant que l'app tourne, et renvoie ceux
  /// qui l'ont lancée (démarrage à froid).
  static Future<List<String>> listen(void Function(List<String> paths) onFiles) async {
    if (!Platform.isAndroid) return const [];
    _channel.setMethodCallHandler((call) async {
      if (call.method == 'files') onFiles(List<String>.from(call.arguments as List));
    });
    final initial = await _channel.invokeListMethod<String>('ready');
    return initial ?? const [];
  }

  static void stop() {
    if (Platform.isAndroid) _channel.setMethodCallHandler(null);
  }

  /// Supprime la copie temporaire (et son dossier unique) créée par le natif.
  static Future<void> discard(String path) async {
    try {
      await File(path).parent.delete(recursive: true);
    } catch (_) {}
  }
}
