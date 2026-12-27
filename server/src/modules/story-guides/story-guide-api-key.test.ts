import { MetadataScanner } from '@nestjs/core';
import { METHOD_METADATA, MODULE_METADATA } from '@nestjs/common/constants';

import { INTERACTIVE_ONLY_KEY } from '../../common/decorators/api-key-policy.decorator';
import { BookGenerationController } from '../book-generation/book-generation.controller';
import { StoryEditsController } from '../story-edits/story-edits.controller';
import { StoryGuidesModule } from './story-guides.module';

type Handlers = Array<{ name: string; handler: object }>;

function routesOf(controller: new (...args: never[]) => unknown): Handlers {
  const prototype = controller.prototype as Record<string, unknown>;
  return new MetadataScanner()
    .getAllMethodNames(prototype)
    .map((name) => ({ name, handler: prototype[name] as object }))
    .filter(({ handler }) => typeof handler === 'function' && Reflect.getMetadata(METHOD_METADATA, handler) !== undefined);
}

describe('story guide routes and API keys', () => {
  const controllers = Reflect.getMetadata(MODULE_METADATA.CONTROLLERS, StoryGuidesModule) as Array<new (...args: never[]) => unknown>;

  it('finds the module controllers it is meant to cover', () => {
    expect(controllers.map((controller) => controller.name).sort()).toEqual([
      'StoryGuideContentController',
      'StoryGuideFixesController',
      'StoryGuidesAdminController',
      'StoryGuidesController',
    ]);
  });

  it.each([
    ['the story guides module', () => controllers],
    ['story edits', () => [StoryEditsController]],
    ['book generation', () => [BookGenerationController]],
  ])('leaves every route of %s open to API keys', (_name, controllersOf) => {
    for (const controller of controllersOf()) {
      expect(Reflect.getMetadata(INTERACTIVE_ONLY_KEY, controller), controller.name).toBeUndefined();
      for (const { name, handler } of routesOf(controller)) {
        expect(Reflect.getMetadata(INTERACTIVE_ONLY_KEY, handler), `${controller.name}.${name}`).toBeUndefined();
      }
    }
  });
});
