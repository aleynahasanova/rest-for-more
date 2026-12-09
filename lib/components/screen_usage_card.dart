import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/material.dart';
import 'package:flutter/services.dart';

import '../theme/app_colors.dart';
import '../theme/app_typography.dart';

enum ScreenUsagePeriod { day, week, month, year }

typedef _Usage = ({int total, int days, DateTime? start, DateTime? end});

class ScreenUsageCard extends StatefulWidget {
  const ScreenUsageCard({
    super.key,
    this.isVisible = true,
    this.onOpenDetails,
    this.period,
  });

  final bool isVisible;
  final VoidCallback? onOpenDetails;
  final ScreenUsagePeriod? period;

  @override
  State<ScreenUsageCard> createState() => _ScreenUsageCardState();
}

class _ScreenUsageCardState extends State<ScreenUsageCard> {
  static const _channel = MethodChannel('rest_for_more/screen_usage');
  static final _accessChanges = const EventChannel(
    'rest_for_more/screen_usage_access_changes',
  ).receiveBroadcastStream();

  late final AppLifecycleListener _lifecycle;
  StreamSubscription<dynamic>? _accessSubscription;
  Future<_Usage?>? _usage;
  bool _settingsOpen = false;

  @override
  void initState() {
    super.initState();
    _lifecycle = AppLifecycleListener(onResume: _refresh);
    if (!kIsWeb && defaultTargetPlatform == TargetPlatform.android) {
      _accessSubscription = _accessChanges.listen(
        (_) => _refresh(),
        // The resume check also works if permission events are unavailable.
        onError: (Object _) {},
      );
    }
    if (widget.isVisible) _usage = _readUsage();
  }

  @override
  void didUpdateWidget(covariant ScreenUsageCard oldWidget) {
    super.didUpdateWidget(oldWidget);
    if (widget.isVisible &&
        (!oldWidget.isVisible || oldWidget.period != widget.period)) {
      _usage = _readUsage();
    }
  }

  @override
  void dispose() {
    unawaited(_accessSubscription?.cancel());
    _lifecycle.dispose();
    super.dispose();
  }

  void _refresh() {
    if (mounted && widget.isVisible) setState(() => _usage = _readUsage());
  }

  Future<_Usage?> _readUsage() async {
    if (kIsWeb || defaultTargetPlatform != TargetPlatform.android) return null;
    final period = widget.period ?? ScreenUsagePeriod.day;
    final data = await _channel.invokeMapMethod<String, Object?>(
      'getUsageSummary',
      {'period': period.name},
    );
    if (data == null) return null;
    return (
      total: data['total'] as int,
      days: data['days'] as int,
      start: DateTime.tryParse(data['start'] as String? ?? ''),
      end: DateTime.tryParse(data['end'] as String? ?? ''),
    );
  }

  Future<void> _openSettings() async {
    if (_settingsOpen) return;
    _settingsOpen = true;
    try {
      await _channel.invokeMethod<void>('openUsageAccessSettings');
      _refresh();
    } on PlatformException {
      if (!mounted) return;
      ScaffoldMessenger.of(context).showSnackBar(
        const SnackBar(content: Text('Could not open Usage Access settings.')),
      );
    } finally {
      _settingsOpen = false;
    }
  }

  String _duration(int milliseconds) {
    final duration = Duration(milliseconds: milliseconds);
    final minutes = duration.inMinutes % 60;
    if (duration.inHours == 0) return '$minutes min';
    return '${duration.inHours} h $minutes min';
  }

  String _dateRange(BuildContext context, _Usage usage) {
    final start = usage.start;
    final end = usage.end;
    if (start == null || end == null) return 'Today';
    final dates = MaterialLocalizations.of(context);
    if (start == end) return dates.formatShortDate(start);
    return '${dates.formatShortDate(start)} – ${dates.formatShortDate(end)}';
  }

  @override
  Widget build(BuildContext context) {
    final radius = BorderRadius.circular(16);
    return Material(
      color: AppColors.surfaceMuted,
      borderRadius: radius,
      child: InkWell(
        borderRadius: radius,
        onTap: widget.onOpenDetails,
        child: Padding(
          padding: const EdgeInsets.all(20),
          child: Column(
            crossAxisAlignment: CrossAxisAlignment.stretch,
            children: [
              if (widget.onOpenDetails != null)
                const Row(
                  children: [
                    Expanded(
                      child: Text('Screen time', style: AppTypography.headline),
                    ),
                    Icon(Icons.chevron_right, color: AppColors.ink),
                  ],
                ),
              FutureBuilder<_Usage?>(
                future: _usage,
                builder: (context, snapshot) {
                  if (snapshot.connectionState != ConnectionState.done) {
                    return const Text('Loading screen time…');
                  }
                  final error = snapshot.error;
                  if (error is PlatformException &&
                      error.code == 'usage_access') {
                    return Column(
                      crossAxisAlignment: CrossAxisAlignment.start,
                      children: [
                        const Text(
                          'To view screen time, select Rest for More in Android Settings and turn on Usage Access.',
                        ),
                        TextButton(
                          onPressed: _openSettings,
                          child: const Text('Open settings'),
                        ),
                      ],
                    );
                  }
                  final usage = snapshot.data;
                  if (usage == null) {
                    return const Text('Screen time unavailable');
                  }
                  return Column(
                    crossAxisAlignment: CrossAxisAlignment.start,
                    children: [
                      Text(
                        _dateRange(context, usage),
                        style: AppTypography.bodyMuted,
                      ),
                      if (widget.period != null) ...[
                        const SizedBox(height: 12),
                        const Text('Total screen time'),
                      ],
                      Text(
                        _duration(usage.total),
                        style: AppTypography.headline,
                      ),
                      if (widget.period != null) ...[
                        const SizedBox(height: 12),
                        Text(
                          widget.period == ScreenUsagePeriod.day
                              ? 'Daily average'
                              : 'Daily average over ${usage.days} recorded days',
                        ),
                        Text(
                          _duration(usage.total ~/ usage.days),
                          style: AppTypography.headline,
                        ),
                      ],
                    ],
                  );
                },
              ),
            ],
          ),
        ),
      ),
    );
  }
}
