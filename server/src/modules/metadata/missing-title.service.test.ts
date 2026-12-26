import { MissingTitleService } from './missing-title.service';

describe('MissingTitleService', () => {
  it('names untitled books when the server starts', async () => {
    const metadataService = { fillMissingTitles: vi.fn().mockResolvedValue(2) };
    await new MissingTitleService(metadataService as never).onApplicationBootstrap();
    expect(metadataService.fillMissingTitles).toHaveBeenCalledWith();
  });

  it('never keeps the server from starting', async () => {
    const metadataService = { fillMissingTitles: vi.fn().mockRejectedValue(new Error('no database')) };
    await expect(new MissingTitleService(metadataService as never).onApplicationBootstrap()).resolves.toBeUndefined();
  });
});
